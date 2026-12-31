package com.tv.shelf.player.files

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Something the viewer has picked on this device. */
class Picked(val address: Uri, val name: String, val sizeBytes: Long)

/** The files on this device itself. All calls block. */
class DeviceFiles(private val context: Context) {
  val freeBytes: Long get() = runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrDefault(Long.MAX_VALUE)

  /** Makes a new file in Downloads, in a folder for this app and there in [folder], which has slashes. It is only seen once [write] is done. */
  fun save(folder: String, name: String, write: (OutputStream) -> Unit) {
    val place = listOf(Environment.DIRECTORY_DOWNLOADS, FOLDER, folder).filter { it.isNotEmpty() }.joinToString("/")
    if (Build.VERSION.SDK_INT >= 29) return saveInStore(place, name, write)
    @Suppress("DEPRECATION")
    val parent = Environment.getExternalStorageDirectory().resolve(place)
    if (!parent.isDirectory && !parent.mkdirs()) throw NotPossible("This device does not let the app save files.")
    val file = parent.resolve(freeName(name, isFolder = false) { parent.resolve(it).exists() })
    val half = File(file.path + Carrier.HALF)
    try {
      half.outputStream().use(write)
      if (!half.renameTo(file)) throw NotPossible("“$name” could not be saved on this device.")
    } finally {
      half.delete()
    }
    MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null)
  }

  @RequiresApi(29)
  private fun saveInStore(place: String, name: String, write: (OutputStream) -> Unit) {
    val files = context.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.MediaColumns.DISPLAY_NAME, name)
      put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(name))
      put(MediaStore.MediaColumns.RELATIVE_PATH, place)
      put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    // It finds a free name by itself.
    val address = runCatching { files.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: throw NotPossible("This device does not let the app save “$name”.")
    try {
      (files.openOutputStream(address) ?: throw NotPossible("“$name” could not be saved on this device.")).use(write)
      files.update(address, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Throwable) {
      runCatching { files.delete(address, null, null) }
      throw e
    }
  }

  /** What another app tells about a file that it has offered. */
  fun about(address: Uri): Picked {
    val (name, size) = context.contentResolver.query(address, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
      if (it.moveToFirst()) it.getString(0) to (if (it.isNull(1)) 0L else it.getLong(1)) else null
    } ?: (null to 0L)
    // It may be called anything there.
    val clean = (name ?: address.lastPathSegment ?: "File").map { if (it in "<>:\"/\\|?*" || it < ' ') '_' else it }.joinToString("").trimEnd('.', ' ').take(200)
    return Picked(address, if (whyNotName(clean) == null) clean else "File", size)
  }
  fun read(address: Uri): InputStream = context.contentResolver.openInputStream(address) ?: throw IOException("$address is not there")

  /** Where one file is kept while another app shows it. The one before is not needed any more. */
  fun placeToOpen(name: String): File {
    val folder = context.cacheDir.resolve("opened")
    folder.deleteRecursively()
    folder.mkdirs()
    return folder.resolve(name)
  }
  val cacheFreeBytes: Long get() = context.cacheDir.usableSpace

  fun openWith(file: File): Intent {
    val address = FileProvider.getUriForFile(context, "${context.packageName}.opened", file)
    return Intent(Intent.ACTION_VIEW).setDataAndType(address, mimeOf(file.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }

  companion object {
    const val FOLDER = "TvShelfPlayer"
    private fun mimeOf(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extensionOf(name)) ?: "application/octet-stream"
  }
}
