package com.tv.shelf.player.photos

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import android.util.LruCache
import androidx.annotation.RequiresApi
import com.tv.shelf.player.data.PcShare
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Loads photos from wherever they are, and keeps small versions of them on the device. [read] is told how many pixels are enough for the longer side. */
class PhotoLoader(private val folder: File, private val read: suspend (Photo, side: Int) -> ByteArray) {
  private val memory = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
  }
  // Each is several megabytes, and takes a slow TV a moment to decode. A PC that is off must not hold up the others.
  private val gates = ConcurrentHashMap<String, Semaphore>()
  private val largeGates = ConcurrentHashMap<String, Semaphore>()
  /** Files that are no pictures after all. Trying again would only take time. */
  private val unreadable = mutableSetOf<String>()

  fun cached(photo: Photo): Bitmap? = memory[key(photo)]

  private val shapes = ConcurrentHashMap<String, Float>()
  /** The width of a photo for a height of 1, or null if it was never loaded. Known for longer than the picture itself. */
  fun shape(photo: Photo): Float? = shapes[photo.id]
  private fun remember(photo: Photo, picture: Bitmap) { shapes[photo.id] = picture.width.toFloat() / picture.height }

  /** For a card. Null if it could not be read. */
  suspend fun load(photo: Photo): Bitmap? = withContext(Dispatchers.IO) {
    val key = key(photo)
    memory[key]?.let { return@withContext it }
    val file = folder.resolve("$key.jpg")
    BitmapFactory.decodeFile(file.path)?.let {
      remember(photo, it)
      memory.put(key, it)
      return@withContext it
    }
    gates.getOrPut(PcShare.pcId(photo.share)) { Semaphore(3) }.withPermit { fetch(photo, SMALL, SMALL) }?.also {
      remember(photo, it)
      memory.put(key, it)
      save(it, file)
    }
  }

  /** As large as the screen has use for. The caller keeps it. */
  suspend fun loadLarge(photo: Photo, width: Int, height: Int): Bitmap? = withContext(Dispatchers.IO) {
    largeGates.getOrPut(PcShare.pcId(photo.share)) { Semaphore(1) }.withPermit { fetch(photo, width, height) }
  }

  private suspend fun fetch(photo: Photo, width: Int, height: Int): Bitmap? {
    // With its size and time: a photo that was still being copied is fine later.
    val key = key(photo)
    if (synchronized(unreadable) { key in unreadable }) return null
    val bytes = try {
      read(photo, maxOf(width, height))
    } catch (_: IOException) {
      return null
    } catch (_: OutOfMemoryError) {
      return null
    }
    val picture = try {
      if (Build.VERSION.SDK_INT >= 28) decode(bytes, width, height) else decodeOld(bytes, width, height)
    } catch (_: IOException) {
      null
    } catch (_: OutOfMemoryError) {
      return null
    }
    if (picture == null) synchronized(unreadable) { unreadable += key }
    return picture
  }

  /** Also turns it the way the camera was held. */
  @RequiresApi(28)
  private fun decode(bytes: ByteArray, width: Int, height: Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
      // The small ones are saved, which the ones in the memory of the graphics chip cannot be.
      decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
      val (w, h) = fitted(info.size.width, info.size.height, width, height)
      decoder.setTargetSize(w, h)
    }

  private fun decodeOld(bytes: ByteArray, width: Int, height: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth <= 0) return null
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (options.outWidth / (options.inSampleSize * 2) >= width || options.outHeight / (options.inSampleSize * 2) >= height) options.inSampleSize *= 2
    val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    val turn = when (runCatching { ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) }.getOrDefault(0)) {
      ExifInterface.ORIENTATION_ROTATE_90 -> 90f
      ExifInterface.ORIENTATION_ROTATE_180 -> 180f
      ExifInterface.ORIENTATION_ROTATE_270 -> 270f
      else -> return picture
    }
    return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, Matrix().apply { postRotate(turn) }, true)
  }

  private fun save(picture: Bitmap, file: File) {
    folder.mkdirs()
    val partial = File(file.path + ".part")
    val written = runCatching { partial.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
    if (!written.getOrDefault(false) || !partial.renameTo(file)) partial.delete()
  }

  /** Lets go of the oldest once there are too many. Blocks. */
  fun tidy() {
    val files = folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }
    var total = 0L
    files.forEach {
      total += it.length()
      if (total > MOST_ON_DISK) it.delete()
    }
  }

  private fun key(photo: Photo) =
    MessageDigest.getInstance("SHA-1").digest("${photo.id}|${photo.sizeBytes}|${photo.modifiedMillis}".toByteArray()).joinToString("") { "%02x".format(it) }

  private companion object {
    const val SMALL = 480
    const val MOST_ON_DISK = 120_000_000L
  }
}

/** How large a picture of [width] by [height] is when it just covers neither side of the room. It never grows. */
internal fun fitted(width: Int, height: Int, roomWidth: Int, roomHeight: Int): Pair<Int, Int> {
  val scale = minOf(1.0, roomWidth / width.toDouble(), roomHeight / height.toDouble())
  return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
}
