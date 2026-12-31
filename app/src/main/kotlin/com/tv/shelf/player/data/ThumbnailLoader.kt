package com.tv.shelf.player.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.core.graphics.scale
import com.tv.shelf.player.gdrive.DriveTree
import com.tv.shelf.player.gdrive.GoogleDrive
import com.hierynomus.smbj.share.File as SmbFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Grabs a still from each video over the network, once, and keeps it on the TV. */
class ThumbnailLoader(private val folder: File, private val drive: GoogleDrive, private val openFile: (share: String, path: String) -> SmbFile) {
  private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
  }
  private val unreadable = mutableSetOf<String>()
  // TVs have few hardware decoders, so take one still at a time.
  private val gate = Semaphore(1)

  fun cached(video: Video): Bitmap? = memory[key(video)]

  /** Null when no still can be taken, for example because the TV cannot decode the format. */
  suspend fun load(video: Video): Bitmap? = withContext(Dispatchers.IO) {
    val key = key(video)
    memory[key]?.let { return@withContext it }
    val file = folder.resolve("$key.jpg")
    BitmapFactory.decodeFile(file.path)?.let { return@withContext it.also { memory.put(key, it) } }
    gate.withPermit {
      if (synchronized(unreadable) { key in unreadable }) return@withPermit null
      frame(video, key, WIDTH)?.shrink(WIDTH)?.also {
        memory.put(key, it)
        save(it, file)
      }
    }
  }

  /** The same still, big enough for the slider. The caller keeps it; it would crowd the small ones out of memory. */
  suspend fun loadLarge(video: Video): Bitmap? = withContext(Dispatchers.IO) {
    val key = key(video)
    val file = folder.resolve("$key-large.jpg")
    BitmapFactory.decodeFile(file.path)?.let { return@withContext it }
    gate.withPermit {
      if (synchronized(unreadable) { key in unreadable }) return@withPermit null
      // Another request may have made it while this one waited.
      BitmapFactory.decodeFile(file.path)?.let { return@withPermit it }
      val frame = frame(video, key, LARGE_WIDTH) ?: return@withPermit null
      // Taking a still is slow, so make the card's one from it too.
      val small = folder.resolve("$key.jpg")
      if (!small.exists()) save(frame.shrink(WIDTH), small)
      frame.shrink(LARGE_WIDTH).also { save(it, file) }
    }
  }

  /** The best still there is already, without reading anything from the video. */
  suspend fun saved(video: Video): Bitmap? = withContext(Dispatchers.IO) {
    val key = key(video)
    BitmapFactory.decodeFile(folder.resolve("$key-large.jpg").path) ?: memory[key] ?: BitmapFactory.decodeFile(folder.resolve("$key.jpg").path)
  }

  private fun frame(video: Video, key: String, width: Int) =
    if (video.share == DriveTree.SHARE) download(video, width) else extract(video, key, width)

  private fun Bitmap.shrink(maxWidth: Int) =
    if (width <= maxWidth) this else scale(maxWidth, (maxWidth * height / width).coerceAtLeast(1))

  private fun download(video: Video, width: Int): Bitmap? = try {
    drive.thumbnail(video, width)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
  } catch (_: IOException) {
    null
  }

  private fun open(video: Video): SmbMediaSource? = try {
    SmbMediaSource(openFile(video.share, video.path), video.sizeBytes)
  } catch (_: IOException) {
    null
  }

  private fun extract(video: Video, key: String, width: Int): Bitmap? {
    val h264 = open(video) ?: return null
    try {
      SoftwareFrame.grab(h264, POSITION, width)?.let { return it }
    } catch (_: Exception) {
      // Damaged, or beyond this decoder. The TV's own may still manage.
    } finally {
      h264.close()
    }
    if (h264.failed) return null
    val source = open(video) ?: return null
    val retriever = MediaMetadataRetriever()
    try {
      retriever.setDataSource(source)
      val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
      val frame = retriever.getFrameAtTime((durationMs * 1000 * POSITION).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
      if (frame != null) return frame
    } catch (_: RuntimeException) {
      // Thrown for any file it cannot parse.
    } finally {
      runCatching { retriever.release() }
      source.close()
    }
    // Try again later if the network was the problem, but not if the file was.
    if (!source.failed) synchronized(unreadable) { unreadable += key }
    return null
  }

  private fun save(bitmap: Bitmap, file: File) {
    folder.mkdirs()
    val partial = File(file.path + ".part")
    val written = runCatching { partial.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
    if (written.getOrDefault(false)) partial.renameTo(file) else partial.delete()
  }

  private fun key(video: Video): String =
    MessageDigest.getInstance("SHA-1").digest("${video.id}|${video.sizeBytes}|${video.modifiedMillis}".toByteArray())
      .joinToString("") { "%02x".format(it) }

  private companion object {
    const val WIDTH = 480
    /** A tenth of the way in is past logos and black frames, and rarely gives anything away. */
    const val POSITION = 0.1
    const val LARGE_WIDTH = 1280
  }
}

private class SmbMediaSource(private val file: SmbFile, private val size: Long) : MediaDataSource() {
  var failed = false
    private set

  // Parsers jump between a file's index and its frames, so keep several recent blocks.
  private val blocks = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, /* accessOrder = */ true) {
    override fun removeEldestEntry(eldest: Map.Entry<Long, ByteArray>) = size > MAX_BLOCKS
  }

  override fun getSize() = size

  @Synchronized
  override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
    if (length == 0) return 0
    if (position >= size) return -1
    val index = position / BLOCK_SIZE
    val block = blocks[index] ?: readBlock(index).also { blocks[index] = it }
    val from = (position % BLOCK_SIZE).toInt()
    val count = minOf(length, block.size - from)
    // The file became shorter than it was when it was listed.
    if (count <= 0) return -1
    block.copyInto(buffer, offset, from, from + count)
    return count
  }

  private fun readBlock(index: Long): ByteArray {
    val start = index * BLOCK_SIZE
    val block = ByteArray(minOf(BLOCK_SIZE.toLong(), size - start).toInt())
    var filled = 0
    try {
      while (filled < block.size) {
        val count = file.read(block, start + filled, filled, block.size - filled)
        if (count <= 0) break
        filled += count
      }
    } catch (e: Exception) {
      failed = true
      throw IOException(e)
    }
    return if (filled == block.size) block else block.copyOf(filled)
  }

  override fun close() {
    runCatching { file.closeSilently() }
  }

  private companion object {
    const val BLOCK_SIZE = 256 * 1024
    const val MAX_BLOCKS = 24
  }
}
