package com.tv.shelf.player.gdrive

import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.NaturalOrder
import com.tv.shelf.player.data.Subtitle
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.files.Entry
import com.tv.shelf.player.files.Kind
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
) {
  val kind: Kind by lazy(LazyThreadSafetyMode.PUBLICATION) {
    when {
      mimeType == DriveTree.FOLDER_TYPE -> Kind.Folder
      // Texts, tables and the like, which are no files at all.
      mimeType.startsWith("application/vnd.google-apps.") -> Kind.Document
      mimeType.startsWith("video/") -> Kind.Video
      mimeType.startsWith("audio/") -> Kind.Sound
      mimeType.startsWith("image/") -> Kind.Photo
      // Drive does not recognise every upload.
      else -> Entry(DriveTree.SHARE, name, isFolder = false, sizeBytes).kind
    }
  }
}

/** Turns the flat list Google gives into the same folders the PC scan gives. */
object DriveTree {
  /** Stands where a PC video has its share name. A real share name cannot contain a colon. */
  const val SHARE = "gdrive:"
  const val FOLDER_TYPE = "application/vnd.google-apps.folder"
  /** What Google calls the top of My Drive. */
  const val ROOT = "root"
  private const val MAX_DEPTH = 20

  /** The videos among [files], which are everything in one folder, with their subtitles. */
  fun videosIn(files: List<DriveFile>): List<Video> = files.filter { it.kind == Kind.Video }.let { videos(it, files) }

  fun soundsIn(files: List<DriveFile>): List<Video> =
    files.filter { it.kind == Kind.Sound }.map { Video(SHARE, path(it), VideoTitle(it.name.substringBeforeLast('.'), null), it.sizeBytes, it.modifiedMillis) }

  /** `folder\file.extension`, made of ids: they stay the same when something is renamed. */
  fun path(file: DriveFile) = "${file.parentId}\\${file.id}.${file.name.extension().filter { it.isLetterOrDigit() }}"

  /** Entries outside [rootId], such as files other people shared, and hidden folders are left out. */
  fun build(files: List<DriveFile>, rootId: String): Drive {
    val children = files.groupBy { it.parentId }
    return Drive(SHARE, folder(rootId, "Google Drive", children, depth = 0))
  }

  private fun folder(id: String, name: String, children: Map<String?, List<DriveFile>>, depth: Int): Folder {
    val entries = children[id].orEmpty()
    val videoFiles = entries.filter { it.isVideo() && !DownloadsScanner.isSample(it.name) && !DownloadsScanner.isCode(it.name, it.sizeBytes) }
    val videos = videos(videoFiles, entries)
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

  private fun videos(videoFiles: List<DriveFile>, all: List<DriveFile>): List<Video> {
    val subtitleFiles = all.filter { it.name.extension() in DownloadsScanner.SUBTITLE_EXTENSIONS }
    return videoFiles.map { file ->
      // Drive allows videos without an extension, and the name rules expect one to drop.
      val fileName = if (file.name.extension() in DownloadsScanner.VIDEO_EXTENSIONS) file.name else "${file.name}."
      Video(
        share = SHARE,
        path = path(file),
        title = VideoTitle.parse(fileName),
        sizeBytes = file.sizeBytes,
        modifiedMillis = file.modifiedMillis,
        subtitles = subtitleFiles
          .filter { DownloadsScanner.ownsSubtitle(fileName, it.name, isOnlyVideo = videoFiles.size == 1) }
          .map { Subtitle(path(it), DownloadsScanner.subtitleLabel(it.name, fileName)) },
        thumbnailUrl = file.thumbnailUrl,
      )
    }
  }

  fun fileId(path: String) = path.substringAfterLast('\\').substringBefore('.')

  private fun DriveFile.isVideo() = mimeType.startsWith("video/") ||
    // Drive does not recognise every upload.
    mimeType == "application/octet-stream" && name.extension() in DownloadsScanner.VIDEO_EXTENSIONS

  private fun String.extension() = substringAfterLast('.', "").lowercase()
}
