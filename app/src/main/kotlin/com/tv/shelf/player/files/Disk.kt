package com.tv.shelf.player.files

import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.smb.ErasableFiles
import com.tv.shelf.player.smb.RemoteEntry
import com.tv.shelf.player.smb.SmbPool
import com.tv.shelf.player.smb.asIOException
import com.tv.shelf.player.smb.rethrowIfInterrupted
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** How much a drive holds. */
data class Room(val freeBytes: Long, val totalBytes: Long)

/** Somewhere to write a new file. */
interface Target : Closeable {
  /** Writes the first [count] of [bytes] at a place in the file. */
  fun write(bytes: ByteArray, count: Int, at: Long)
  fun cutAt(size: Long): Unit = throw UnsupportedOperationException()
}

/** Goes only one way. */
class StreamTarget(private val stream: OutputStream) : Target {
  override fun write(bytes: ByteArray, count: Int, at: Long) = stream.write(bytes, 0, count)
  override fun close() = stream.close()
}

/** What the file explorer needs of the PCs. An interface so that it can be tested without one. All calls block, and nothing is ever replaced unless they say so. */
interface Disk : ErasableFiles {
  /** What there is to see in a folder: not what belongs to Windows itself, which [listAll] has too. */
  fun browse(share: String, path: String): List<RemoteEntry>
  /** Null if there is nothing. */
  fun find(share: String, path: String): RemoteEntry?
  fun room(share: String): Room
  fun createFolder(share: String, path: String)
  /** Also moves it, within one share. */
  fun rename(share: String, from: String, to: String, replaces: Boolean = false)
  /** Makes a new file with the content and the time of another. [onBytes] hears of every piece, and may throw to stop. */
  fun copy(fromShare: String, from: String, toShare: String, to: String, onBytes: (Long) -> Unit)
  fun read(share: String, path: String): InputStream
  fun create(share: String, path: String): Target
}

/** All PCs in one, with the names that [PcShare] gives their shares. */
class Disks(private val poolOf: (pcId: String) -> SmbPool) : Disk {
  private inline fun <T> on(share: String, block: SmbPool.(name: String) -> T): T = try {
    poolOf(PcShare.pcId(share)).block(PcShare.name(share))
  } catch (e: Exception) {
    // The library has exceptions of its own for a lost connection.
    e.rethrowIfInterrupted()
    throw e.asIOException()
  }

  override fun listAll(share: String, path: String) = on(share) { listAll(it, path) }
  override fun deleteFile(share: String, path: String) = on(share) { deleteFile(it, path) }
  override fun deleteEmptyFolder(share: String, path: String) = on(share) { deleteEmptyFolder(it, path) }
  override fun browse(share: String, path: String) = on(share) { browse(it, path) }
  override fun find(share: String, path: String) = on(share) { find(it, path) }
  override fun room(share: String) = on(share) { room(it).let { (free, total) -> Room(free, total) } }
  override fun createFolder(share: String, path: String) = on(share) { createFolder(it, path) }
  override fun rename(share: String, from: String, to: String, replaces: Boolean) = on(share) { rename(it, from, to, replaces) }
  override fun read(share: String, path: String): InputStream = on(share) { read(it, path) }
  override fun create(share: String, path: String): Target = on(share) { create(it, path) }.let { file ->
    object : Target {
      override fun write(bytes: ByteArray, count: Int, at: Long) = on(share) { file.write(bytes, count, at) }
      override fun cutAt(size: Long) = on(share) { file.cutAt(size) }
      override fun close() = on(share) { file.close() }
    }
  }

  override fun copy(fromShare: String, from: String, toShare: String, to: String, onBytes: (Long) -> Unit) {
    // One PC can do it by itself, and nothing has to come over the network.
    if (PcShare.pcId(fromShare) == PcShare.pcId(toShare)) {
      // Whoever stops it must not be taken for a lost connection.
      var stop: Throwable? = null
      try {
        on(fromShare) {
          copy(it, from, PcShare.name(toShare), to) { count ->
            try {
              onBytes(count)
            } catch (e: Throwable) {
              stop = e
              throw e
            }
          }
        }
      } catch (e: IOException) {
        throw stop ?: e
      }
      return
    }
    val time = find(fromShare, from)?.modifiedMillis ?: throw IOException("$from is not there")
    read(fromShare, from).use { source -> create(toShare, to).use { target -> pump(source, target, onBytes) } }
    on(toShare) { setTime(it, to, time) }
  }
}

/** Sends everything from [source] to [target]. */
fun pump(source: InputStream, target: Target, onBytes: (Long) -> Unit) {
  val buffer = ByteArray(SmbPool.MAX_READ)
  var at = 0L
  while (true) {
    val count = source.read(buffer)
    if (count < 0) return
    target.write(buffer, count, at)
    at += count
    onBytes(count.toLong())
  }
}
