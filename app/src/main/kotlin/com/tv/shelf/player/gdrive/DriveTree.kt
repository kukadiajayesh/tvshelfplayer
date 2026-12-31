package com.tv.shelf.player.gdrive

import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.NaturalOrder
import com.tv.shelf.player.data.Subtitle
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.smb.DownloadsScanner

/** One entry of a Google Drive, as the Drive API describes it. */
data class DriveFile(
  val id: String,
  val name: String,
  val mimeType: String,
  val parentId: String?,
  val sizeBytes: Long = 0,
  val modifiedMillis: Long = 0,
  val thumbnailUrl: String? = null,
)

/** Turns the flat list Google gives into the same folders the PC scan gives. */
object DriveTree {
  /** Stands where a PC video has its share name. A real share name cannot contain a colon. */
  const val SHARE = "gdrive:"
  const val FOLDER_TYPE = "application/vnd.google-apps.folder"
  private const val MAX_DEPTH = 20

  /** Entries outside [rootId], such as files other people shared, and hidden folders are left out. */
  fun build(files: List<DriveFile>, rootId: String): Drive {
    val children = files.groupBy { it.parentId }
    return Drive(SHARE, folder(rootId, "Google Drive", children, depth = 0))
  }

  private fun folder(id: String, name: String, children: Map<String?, List<DriveFile>>, depth: Int): Folder {
    val entries = children[id].orEmpty()
    val videoFiles = entries.filter { it.isVideo() && !DownloadsScanner.isSample(it.name) && !DownloadsScanner.isCode(it.name, it.sizeBytes) }
    val subtitleFiles = entries.filter { it.name.extension() in DownloadsScanner.SUBTITLE_EXTENSIONS }
    val videos = videoFiles.map { file ->
      // Drive allows videos without an extension, and the name rules expect one to drop.
      val fileName = if (file.name.extension() in DownloadsScanner.VIDEO_EXTENSIONS) file.name else "${file.name}."
      Video(
        share = SHARE,
        path = file.path(),
        title = VideoTitle.parse(fileName),
        sizeBytes = file.sizeBytes,
        modifiedMillis = file.modifiedMillis,
        subtitles = subtitleFiles
          .filter { DownloadsScanner.ownsSubtitle(fileName, it.name, isOnlyVideo = videoFiles.size == 1) }
          .map { Subtitle(it.path(), DownloadsScanner.subtitleLabel(it.name, fileName)) },
        thumbnailUrl = file.thumbnailUrl,
      )
    }
    val folders = if (depth >= MAX_DEPTH) emptyList() else entries
      // A leading dot marks a hidden folder, as on the PC.
      .filter { it.mimeType == FOLDER_TYPE && !it.name.startsWith('.') && !DownloadsScanner.isSkipped(it.name) }
      .map { folder(it.id, VideoTitle.parse("${it.name}.").name, children, depth + 1) }
      .filter { it.videoCount > 0 }
    // As on the PC, a folder holding a single video is just wrapping for it.
    val (wrappers, rest) = folders.partition { it.videoCount == 1 }
    return Folder(
      share = SHARE,
      path = id,
      name = name,
      folders = rest.sortedWith(compareBy(NaturalOrder) { it.name }),
      videos = (videos + wrappers.flatMap { it.allVideos() }).sortedWith(compareBy(NaturalOrder) { it.title.name }),
    )
  }

  /** `folder\file.extension`, made of ids: they stay the same when something is renamed. */
  private fun DriveFile.path() = "$parentId\\$id.${name.extension().filter { it.isLetterOrDigit() }}"
  fun fileId(path: String) = path.substringAfterLast('\\').substringBefore('.')

  private fun DriveFile.isVideo() = mimeType.startsWith("video/") ||
    // Drive does not recognise every upload.
    mimeType == "application/octet-stream" && name.extension() in DownloadsScanner.VIDEO_EXTENSIONS

  private fun String.extension() = substringAfterLast('.', "").lowercase()
}
