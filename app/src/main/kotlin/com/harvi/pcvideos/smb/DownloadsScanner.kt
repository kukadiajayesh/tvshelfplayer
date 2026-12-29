package com.harvi.pcvideos.smb

import com.harvi.pcvideos.data.Drive
import com.harvi.pcvideos.data.Folder
import com.harvi.pcvideos.data.NaturalOrder
import com.harvi.pcvideos.data.Subtitle
import com.harvi.pcvideos.data.Video
import com.harvi.pcvideos.data.VideoTitle
import java.io.IOException
import java.io.InterruptedIOException

/** Finds the videos inside the Downloads folder of a shared drive. Nothing else on the drive is read. */
class DownloadsScanner(private val files: RemoteFiles) {

  /** Returns null when the drive has no Downloads folder. */
  fun scan(share: String): Drive? {
    val path = when {
      // The Downloads folder may be shared directly instead of the whole drive.
      isDownloads(share) -> ""
      else -> files.list(share, "").firstOrNull { it.isDirectory && isDownloads(it.name) }?.name ?: return null
    }
    return Drive(share, scanFolder(share, path, path.ifEmpty { share }, depth = 0))
  }

  private fun scanFolder(share: String, path: String, name: String, depth: Int): Folder {
    val entries = files.list(share, path)
    fun child(entry: RemoteEntry) = if (path.isEmpty()) entry.name else "$path\\${entry.name}"

    val videoFiles = entries.filter { !it.isDirectory && it.name.extension() in VIDEO_EXTENSIONS && !isSample(it.name) }
    val subtitleFiles = entries.filter { !it.isDirectory && it.name.extension() in SUBTITLE_EXTENSIONS }
    val videos = videoFiles.map { file ->
      val base = file.name.substringBeforeLast('.')
      Video(
        share = share,
        path = child(file),
        title = VideoTitle.parse(file.name),
        sizeBytes = file.sizeBytes,
        modifiedMillis = file.modifiedMillis,
        subtitles = subtitleFiles
          // Alone in its folder, a video owns every subtitle there, whatever the names are.
          .filter { videoFiles.size == 1 || it.name.substringBeforeLast('.').let { s -> s.equals(base, true) || s.startsWith("$base.", true) } }
          .map { Subtitle(child(it), subtitleLabel(it.name, base)) },
      )
    }

    val scanned = if (depth >= MAX_DEPTH) emptyList() else entries
      .filter { it.isDirectory && !it.name.equals("sample", ignoreCase = true) }
      .mapNotNull { dir ->
        try {
          scanFolder(share, child(dir), dir.name, depth + 1)
        } catch (e: InterruptedIOException) {
          throw e
        } catch (e: IOException) {
          // One locked folder must not hide the rest. A lost connection has no status and still fails.
          if (e.apiStatus() == null) throw e
          null
        }
      }
      .filter { it.videoCount > 0 }

    // A folder holding a single video is just wrapping for it, so show the video itself.
    val (wrappers, folders) = scanned.partition { it.videoCount == 1 }
    return Folder(
      share = share,
      path = path,
      // The parser expects a file name, so give it an extension to drop.
      name = if (depth == 0) name else VideoTitle.parse("$name.").name,
      folders = folders.sortedWith(compareBy(NaturalOrder) { it.name }),
      videos = (videos + wrappers.flatMap { it.allVideos() }).sortedWith(compareBy(NaturalOrder) { it.title.name }),
    )
  }

  private fun subtitleLabel(fileName: String, videoBase: String): String {
    val base = fileName.substringBeforeLast('.')
    return base.takeIf { it.startsWith(videoBase, true) }?.drop(videoBase.length)?.trim('.', ' ', '_', '-')
      ?.ifEmpty { "External" } ?: base
  }

  companion object {
    private const val MAX_DEPTH = 6
    private val DOWNLOADS_NAMES = setOf("downloads", "download")
    val VIDEO_EXTENSIONS = setOf(
      "mp4", "m4v", "mkv", "webm", "avi", "mov", "ts", "m2ts", "mts", "mpg", "mpeg", "vob", "flv", "wmv", "3gp", "ogv",
    )
    val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt")
    private val sample = Regex("""(?:^|[.\-_ ])sample$""", RegexOption.IGNORE_CASE)

    fun isDownloads(name: String) = name.lowercase() in DOWNLOADS_NAMES
    private fun isSample(name: String) = sample.containsMatchIn(name.substringBeforeLast('.'))
  }
}

private fun String.extension() = substringAfterLast('.', "").lowercase()
