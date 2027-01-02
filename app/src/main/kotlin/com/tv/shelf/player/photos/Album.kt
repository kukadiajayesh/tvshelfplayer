package com.tv.shelf.player.photos

import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.driveLetter
import com.tv.shelf.player.smb.DownloadsScanner
import com.tv.shelf.player.smb.RemoteFiles
import com.tv.shelf.player.smb.apiStatus
import java.io.IOException
import java.io.InterruptedIOException

/** What stands for the share of a photo that was picked from Google Photos and is on this device. */
const val PICKED_SHARE = "gphotos:"
/** The same for a photo in an album that was chosen in Google Photos, and that stays there. */
const val LINKED_SHARE = "gambient:"

data class Photo(val share: String, val path: String, val sizeBytes: Long, val modifiedMillis: Long, private val title: String? = null,
  /** The width for a height of 1, if somebody has told. */
  val shape: Float? = null,
) {
  val id get() = "$share\\$path"
  val name get() = title ?: path.substringAfterLast('\\')
}

/** The photos right in one folder, the newest first. */
data class Album(val share: String, val path: String, val name: String, val photos: List<Photo>) {
  val id get() = "$share\\$path"
  val newest get() = photos.first().modifiedMillis
  /** And not on a PC. */
  val isFromGoogle get() = share == PICKED_SHARE || share == LINKED_SHARE
  /** Where it is, as Windows writes it. */
  val place get() = "${driveLetter(share)?.let { "$it:" } ?: PcShare.name(share)}\\$path".trimEnd('\\')
}

/** Finds the folders with photos in them, in Downloads and in the folders that Windows and cameras have for pictures. */
class PhotoScanner(private val files: RemoteFiles) {

  /** Hands over each album as soon as it is found, because looking through everything can take a while. */
  fun scan(share: String, onAlbum: (Album) -> Unit) {
    val shareName = PcShare.name(share)
    // Such a folder may be shared by itself.
    if (isRoot(shareName)) return visit(share, "", shareName, 0, onAlbum)
    files.list(share, "").filter { it.isDirectory && !it.isHidden && isRoot(it.name) }.forEach { visit(share, it.name, it.name, 0, onAlbum) }
  }

  private fun visit(share: String, path: String, name: String, depth: Int, onAlbum: (Album) -> Unit) {
    val entries = try {
      files.list(share, path)
    } catch (e: InterruptedIOException) {
      throw e
    } catch (e: IOException) {
      // One locked folder must not hide the rest. A lost connection has no status and still fails.
      if (e.apiStatus() == null) throw e
      return
    }
    fun child(name: String) = if (path.isEmpty()) name else "$path\\$name"
    val photos = entries.filter { !it.isDirectory && !it.isHidden && isPhoto(it.name, it.sizeBytes) }
      .map { Photo(share, child(it.name), it.sizeBytes, it.modifiedMillis) }
      .sortedWith(compareByDescending<Photo> { it.modifiedMillis }.thenBy { it.name })
    if (photos.isNotEmpty()) onAlbum(Album(share, path, name, photos))
    if (depth < MAX_DEPTH) entries.filter { it.isDirectory && !it.isHidden && !it.name.startsWith('.') && !DownloadsScanner.isSkipped(it.name) }
      .forEach { visit(share, child(it.name), it.name, depth + 1, onAlbum) }
  }

  companion object {
    private const val MAX_DEPTH = 6
    private val ROOTS = setOf("downloads", "download", "pictures", "photos", "dcim")
    private val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
    /** Smaller ones are icons and parts of web pages. */
    private const val SMALLEST = 40_000L

    fun isRoot(name: String) = name.lowercase() in ROOTS
    fun isPhoto(name: String, sizeBytes: Long) = name.substringAfterLast('.', "").lowercase() in EXTENSIONS && sizeBytes >= SMALLEST
  }
}
