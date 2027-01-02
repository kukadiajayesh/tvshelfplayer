package com.tv.shelf.player.movies

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The sizes the app needs of TMDB's pictures. */
enum class ArtSize(val folder: String, val shrink: Int) {
  CARD("w780", 2), SLIDE("w1280", 1), POSTER("w185", 1)
}

/** Fetches pictures from TMDB once and keeps them on the TV. */
class ArtLoader(private val folder: File) {
  private val memory = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
  }

  private val locks = ConcurrentHashMap<String, Mutex>()

  fun cached(path: String, size: ArtSize): Bitmap? = memory[key(path, size)]

  /** [path] is what TMDB gave, such as `/abc.jpg`. Null when it cannot be fetched now. */
  suspend fun load(path: String, size: ArtSize): Bitmap? = withContext(Dispatchers.IO) {
    val key = key(path, size)
    memory[key]?.let { return@withContext it }
    val file = folder.resolve(key)
    // Two cards may want the same picture; the second waits for the first.
    locks.computeIfAbsent(key) { Mutex() }.withLock { fetch(path, size, key, file) }
  }

  private suspend fun fetch(path: String, size: ArtSize, key: String, file: File): Bitmap? {
    memory[key]?.let { return it }
    return try {
      if (!file.exists()) {
        val bytes = runInterruptible { Http.request("TMDB pictures", "https://image.tmdb.org/t/p/${size.folder}/${path.trim('/')}") }
        folder.mkdirs()
        val partial = File(file.path + ".part")
        partial.writeBytes(bytes)
        partial.renameTo(file)
      }
      val options = BitmapFactory.Options().apply { inSampleSize = size.shrink }
      // The slider keeps its own few; they would crowd out the cards.
      BitmapFactory.decodeFile(file.path, options)?.also { if (size != ArtSize.SLIDE) memory.put(key, it) }
    } catch (_: IOException) {
      null
    }
  }

  private fun key(path: String, size: ArtSize) = "${size.folder}-${path.filter { it.isLetterOrDigit() || it == '.' }}"
}
