package com.tv.shelf.player.smb

import com.hierynomus.mserref.NtStatus
import com.tv.shelf.player.data.Video
import java.io.IOException

/** What deleting needs of a PC. */
interface ErasableFiles {
  /** Really everything in a folder, also what is hidden. */
  fun listAll(share: String, path: String): List<RemoteEntry>
  fun deleteFile(share: String, path: String)
  /** Fails if there is anything in it. */
  fun deleteEmptyFolder(share: String, path: String)
}

data class DoomedFile(val path: String, val sizeBytes: Long, val modifiedMillis: Long) {
  val name get() = path.substringAfterLast('\\')
  val isVideo get() = path.substringAfterLast('.', "").lowercase() in VideoScanner.VIDEO_EXTENSIONS
}

/** Exactly what will be deleted, found out before asking. [folders] has the innermost first. */
data class Doomed(
  val share: String,
  val files: List<DoomedFile>,
  val folders: List<String>,
  /** It is about a file, and [folders] at most has the one that would be left behind empty. */
  val isOneVideo: Boolean = false,
) {
  val bytes get() = files.sumOf { it.sizeBytes }
  val videoCount get() = files.count { it.isVideo }
}

class NotDeletable(message: String) : IOException(message)

/** It went wrong after [count] files had been deleted already. If those were [all] of them, only empty folders are left. */
class PartlyDeleted(val count: Int, val all: Boolean, cause: IOException) : IOException(cause)

/**
 * Deletes for good: Windows has no recycle bin for what goes over the network. So it only ever deletes what was
 * listed before and is still the same, and nothing outside [root], the folder the app looks in for videos.
 */
class Eraser(
  private val files: ErasableFiles, private val share: String, private val root: String,
  /** What to do when something has changed in the meantime. */
  private val advice: String = "Look for new videos on Home, and try again.", private val pause: () -> Unit = { Thread.sleep(400) },
) {
  fun folder(path: String): Doomed {
    checkPlace(path)
    val found = mutableListOf<DoomedFile>()
    val folders = mutableListOf<String>()
    fun visit(folder: String) {
      files.listAll(share, folder).forEach { entry ->
        // What is behind a link may be anywhere, and somebody else may need it.
        if (entry.isLink) throw NotDeletable("There is a link to another place in this folder. Delete it on the PC instead.")
        if (entry.isDirectory) visit("$folder\\${entry.name}") else found += entry.at(folder)
      }
      folders += folder
    }
    visit(path)
    return Doomed(share, found, folders)
  }

  /** Exactly what was picked: these files as they were shown, and everything in these folders. */
  fun picked(files: List<DoomedFile>, folders: List<String>): Doomed {
    files.forEach { checkPlace(it.path) }
    val whole = folders.map(::folder)
    return Doomed(share, files + whole.flatMap { it.files }, whole.flatMap { it.folders })
  }

  /** The file of [video] with the subtitles that are named after it. */
  fun video(video: Video): Doomed {
    checkPlace(video.path)
    val folder = video.directory
    val entries = files.listAll(share, folder)
    val file = entries.firstOrNull { !it.isDirectory && "$folder\\${it.name}".trimStart('\\') == video.path } ?: throw NotDeletable("It is not there any more. Look for new videos on Home.")
    if (file.isLink) throw NotDeletable("This is a link to another place. Delete it on the PC instead.")
    if (file.sizeBytes != video.sizeBytes || file.modifiedMillis != video.modifiedMillis) throw NotDeletable("$CHANGED $advice")
    val others = entries.filter { it != file && !it.isDirectory && (it.extension in VideoScanner.VIDEO_EXTENSIONS || it.sizeBytes > LARGE) }
    val subtitles = entries.filter {
      !it.isDirectory && !it.isLink && it.extension in VideoScanner.SUBTITLE_EXTENSIONS && isNamedAfter(file, it) && others.none { other -> isNamedAfter(other, it) }
    }
    val doomed = listOf(file) + subtitles
    // A film often has a folder of its own, which would be left behind empty.
    val isAlone = entries.size == doomed.size && isInside(root, folder) && !VideoScanner.isBroad(share, folder)
    return Doomed(share, doomed.map { it.at(folder) }, if (isAlone) listOf(folder) else emptyList(), isOneVideo = true)
  }

  /** Whatever has been added since the listing stays, and its folder with it. If anything has changed, nothing is deleted. */
  fun erase(doomed: Doomed, onFile: (DoomedFile) -> Unit = {}) {
    (doomed.files.map { it.path } + doomed.folders).forEach(::checkPlace)
    val left = doomed.files.groupBy { it.path.substringBeforeLast('\\', "") }.flatMap { (folder, expected) ->
      val now = files.listAll(share, folder).associateBy { it.name }
      expected.filter { file ->
        val entry = now[file.name] ?: return@filter false
        if (entry.isLink || entry.isDirectory || entry.at(folder) != file) throw NotDeletable("$CHANGED $advice")
        true
      }
    }
    var count = 0
    try {
      left.forEach { file ->
        onFile(file)
        unlessGone { files.deleteFile(share, file.path) }
        count++
      }
      doomed.folders.forEach { path ->
        // An empty folder is not worth an error when the film itself is gone.
        if (doomed.isOneVideo) runCatching { removeFolder(path) } else removeFolder(path)
      }
    } catch (e: IOException) {
      throw if (count > 0) PartlyDeleted(count, all = count == left.size, e) else e
    }
  }

  /** Windows only lets go of a deleted file once everybody has closed it, such as a picture that is being made of it. */
  private fun removeFolder(path: String) {
    repeat(3) {
      try {
        return unlessGone { files.deleteEmptyFolder(share, path) }
      } catch (e: IOException) {
        if (e.apiStatus() != NtStatus.STATUS_DIRECTORY_NOT_EMPTY) throw e
        pause()
      }
    }
    unlessGone { files.deleteEmptyFolder(share, path) }
  }

  /** Inside [root] by its name, and really: none of the folders on the way there is a link. */
  private fun checkPlace(path: String) {
    if (!isInside(root, path)) throw NotDeletable("Only what is inside the folders with your videos can be deleted.")
    var parent = root
    path.removePrefix(root).trimStart('\\').split('\\').dropLast(1).forEach { name ->
      if (parent to name !in safe) {
        if (files.listAll(share, parent).any { it.name == name && it.isLink }) throw NotDeletable("This folder is a link to another place. Delete it on the PC instead.")
        safe += parent to name
      }
      parent = if (parent.isEmpty()) name else "$parent\\$name"
    }
  }
  /** Folders that turned out not to be links. An eraser is only used once. */
  private val safe = mutableSetOf<Pair<String, String>>()

  private fun unlessGone(delete: () -> Unit) {
    try {
      delete()
    } catch (e: IOException) {
      if (e.apiStatus() !in GONE) throw e
    }
  }

  private fun RemoteEntry.at(folder: String) = DoomedFile(if (folder.isEmpty()) name else "$folder\\$name", sizeBytes, modifiedMillis)
  private val RemoteEntry.extension get() = name.substringAfterLast('.', "").lowercase()
  private fun isNamedAfter(video: RemoteEntry, subtitle: RemoteEntry) = VideoScanner.ownsSubtitle(video.name, subtitle.name, isOnlyVideo = false)

  companion object {
    private const val CHANGED = "It has changed on the PC since the app last looked."
    /** Hardly anything else than a video, also with an extension the app does not know. */
    private const val LARGE = 50_000_000L
    private val GONE = setOf(NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NO_SUCH_FILE)

    /** Whether [path] is really below [root], and not [root] itself. An empty [root] is the whole share. */
    fun isInside(root: String, path: String): Boolean {
      val parts = path.split('\\')
      if (parts.any { it.isBlank() || it == "." || it == ".." || '/' in it }) return false
      return root.isEmpty() || path.startsWith("$root\\")
    }
  }
}
