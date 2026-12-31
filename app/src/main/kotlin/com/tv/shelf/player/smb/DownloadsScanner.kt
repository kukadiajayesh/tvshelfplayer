package com.tv.shelf.player.smb

import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.NaturalOrder
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.Subtitle
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import java.io.IOException
import java.io.InterruptedIOException

/** Finds the videos inside the Downloads folder of a shared drive. Hidden folders and the rest of the drive are never read. */
class DownloadsScanner(private val files: RemoteFiles) {

  /** Returns null when the drive has no Downloads folder. */
  fun scan(share: String): Drive? {
    val path = when {
      // The Downloads folder may be shared directly instead of the whole drive.
      isDownloads(PcShare.name(share)) -> ""
      else -> files.list(share, "").firstOrNull { it.isDirectory && !it.isHiddenFolder() && isDownloads(it.name) }?.name ?: return null
    }
    return Drive(share, scanFolder(share, path, path.ifEmpty { PcShare.name(share) }, depth = 0))
  }

  private fun scanFolder(share: String, path: String, name: String, depth: Int): Folder {
    val entries = files.list(share, path)
    fun child(entry: RemoteEntry) = if (path.isEmpty()) entry.name else "$path\\${entry.name}"

    val videoFiles = entries.filter { !it.isDirectory && it.name.extension() in VIDEO_EXTENSIONS && !isSample(it.name) && !isCode(it.name, it.sizeBytes) }
    val subtitleFiles = entries.filter { !it.isDirectory && it.name.extension() in SUBTITLE_EXTENSIONS }
    val videos = videoFiles.map { file ->
      Video(
        share = share,
        path = child(file),
        title = VideoTitle.parse(file.name),
        sizeBytes = file.sizeBytes,
        modifiedMillis = file.modifiedMillis,
        subtitles = subtitleFiles
          .filter { ownsSubtitle(file.name, it.name, isOnlyVideo = videoFiles.size == 1) }
          .map { Subtitle(child(it), subtitleLabel(it.name, file.name)) },
      )
    }

    val scanned = if (depth >= MAX_DEPTH) emptyList() else entries
      .filter { it.isDirectory && !it.isHiddenFolder() && !isSkipped(it.name) }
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

  companion object {
    private const val MAX_DEPTH = 6
    private val DOWNLOADS_NAMES = setOf("downloads", "download")
    val VIDEO_EXTENSIONS = setOf(
      "mp4", "m4v", "mkv", "webm", "avi", "mov", "ts", "m2ts", "mts", "mpg", "mpeg", "vob", "flv", "wmv", "3gp", "ogv",
    )
    val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt")
    private val sample = Regex("""(?:^|[.\-_ ])sample$""", RegexOption.IGNORE_CASE)

    fun isDownloads(name: String) = name.lowercase() in DOWNLOADS_NAMES
    /** Folders of previews, and of code libraries: those hold thousands of folders and no films. */
    fun isSkipped(folderName: String) = folderName.lowercase() in setOf("sample", "node_modules")

    fun isSample(name: String) = sample.containsMatchIn(name.substringBeforeLast('.'))

    /** TypeScript code has the same extensions as MPEG recordings, but real recordings are far bigger. */
    fun isCode(name: String, sizeBytes: Long) = name.extension() in setOf("ts", "mts") && sizeBytes < 1_000_000

    /** Alone in its folder, a video owns every subtitle there, whatever the names are. */
    fun ownsSubtitle(videoName: String, subtitleName: String, isOnlyVideo: Boolean): Boolean {
      val base = videoName.substringBeforeLast('.')
      val subtitle = subtitleName.substringBeforeLast('.')
      return isOnlyVideo || subtitle.equals(base, true) || subtitle.startsWith("$base.", true)
    }

    fun subtitleLabel(subtitleName: String, videoName: String): String {
      val base = subtitleName.substringBeforeLast('.')
      val videoBase = videoName.substringBeforeLast('.')
      return base.takeIf { it.startsWith(videoBase, true) }?.drop(videoBase.length)?.trim('.', ' ', '_', '-')
        ?.ifEmpty { "External" } ?: base
    }
  }
}

/** Hidden in Windows, or by the leading dot that other systems and many tools use. */
private fun RemoteEntry.isHiddenFolder() = isHidden || name.startsWith('.')

private fun String.extension() = substringAfterLast('.', "").lowercase()
