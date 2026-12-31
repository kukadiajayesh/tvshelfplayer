package com.tv.shelf.player.edit

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.SeekableMuxerOutput
import com.tv.shelf.player.files.Target
import java.nio.ByteBuffer

/** Writes a video straight to a PC. It comes in small pieces, and collecting them saves a trip over the network for each. */
@OptIn(UnstableApi::class)
class PcOutput(private val target: Target) : SeekableMuxerOutput {
  private val buffer = ByteArray(1024 * 1024)
  private var count = 0
  /** Where in the file the buffer begins. */
  private var start = 0L
  private var size = 0L
  private var isClosed = false

  override fun write(source: ByteBuffer): Int {
    val all = source.remaining()
    while (source.hasRemaining()) {
      val piece = minOf(source.remaining(), buffer.size - count)
      source.get(buffer, count, piece)
      count += piece
      if (count == buffer.size) flush()
    }
    size = maxOf(size, start + count)
    return all
  }

  private fun flush() {
    if (count > 0) target.write(buffer, count, start)
    start += count
    count = 0
  }

  override fun getPosition() = start + count
  override fun setPosition(position: Long) {
    if (position == getPosition()) return
    flush()
    start = position
  }
  override fun getSize() = size
  override fun truncate(size: Long) {
    flush()
    if (size >= this.size) return
    target.cutAt(size)
    this.size = size
    start = minOf(start, size)
  }
  override fun isOpen() = !isClosed
  override fun close() {
    if (isClosed) return
    isClosed = true
    target.use { flush() }
  }
}
