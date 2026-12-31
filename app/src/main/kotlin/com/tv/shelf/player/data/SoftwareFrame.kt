package com.tv.shelf.player.data

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecList
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import java.io.IOException

/**
 * Takes a still from an H.264 video with Android's own decoder instead of the TV's.
 * Some TV decoders leave out the colour of every other stripe when they hand a frame to an app,
 * although the same video plays fine.
 */
object SoftwareFrame {
  /** A still from [position] (0 to 1) into the video, at least [width] wide if the video is. Null if it is not H.264. */
  fun grab(source: MediaDataSource, position: Double, width: Int): Bitmap? {
    val extractor = MediaExtractor()
    try {
      extractor.setDataSource(source)
      val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MIME } ?: return null
      val format = extractor.getTrackFormat(track)
      extractor.selectTrack(track)
      val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0
      extractor.seekTo((duration * position).toLong(), MediaExtractor.SEEK_TO_CLOSEST_SYNC)
      return decode(extractor, format, width)
    } finally {
      extractor.release()
    }
  }

  private fun decode(extractor: MediaExtractor, format: MediaFormat, width: Int): Bitmap? {
    val codec = MediaCodec.createByCodecName(decoderName ?: return null)
    try {
      // Only what the decoder needs: the TV adds settings of its own that are meant for its hardware.
      val clean = MediaFormat.createVideoFormat(MIME, format.getInteger(MediaFormat.KEY_WIDTH), format.getInteger(MediaFormat.KEY_HEIGHT))
      listOf("csd-0", "csd-1").forEach { key -> format.getByteBuffer(key)?.let { clean.setByteBuffer(key, it) } }
      if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) clean.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
      clean.setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatYUV420Flexible)
      codec.configure(clean, null, null, 0)
      codec.start()

      var frameSent = false
      var endSent = false
      val info = MediaCodec.BufferInfo()
      val giveUpAt = SystemClock.elapsedRealtime() + TIMEOUT_MS
      while (SystemClock.elapsedRealtime() < giveUpAt) {
        if (!endSent) {
          val input = codec.dequeueInputBuffer(STEP_US)
          if (input >= 0) {
            // One key frame is a whole picture. Ending right after it makes the decoder hand it over.
            val size = if (frameSent) -1 else extractor.readSampleData(codec.getInputBuffer(input)!!, 0)
            if (size >= 0) {
              codec.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
              frameSent = true
            } else {
              codec.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
              endSent = true
            }
          }
        }
        val output = codec.dequeueOutputBuffer(info, STEP_US)
        if (output >= 0) {
          if (info.size > 0) return codec.getOutputImage(output)?.use { it.toBitmap(width, isFullRange(codec.outputFormat)) }
          if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return null
          codec.releaseOutputBuffer(output, false)
        }
      }
      throw IOException("The decoder did not answer")
    } finally {
      codec.release()
    }
  }

  private fun isFullRange(format: MediaFormat) =
    format.containsKey(MediaFormat.KEY_COLOR_RANGE) && format.getInteger(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL

  private fun Image.toBitmap(width: Int, isFullRange: Boolean): Bitmap {
    val crop = cropRect
    // Averaging whole blocks of pixels shrinks 4K frames on the way, which saves a lot of memory.
    val block = (crop.width() / width).coerceAtLeast(1)
    val columns = crop.width() / block
    val rows = crop.height() / block
    val (yPlane, uPlane, vPlane) = planes
    val (yBuffer, uBuffer, vBuffer) = planes.map { it.buffer }
    // HD video uses other colour weights than SD.
    val (vToR, uToG, vToG, uToB) = if (crop.height() >= 720) HD else SD
    val pixels = IntArray(columns * rows)
    for (row in 0 until rows) {
      val top = crop.top + row * block
      val chromaRow = (top + block / 2) / 2
      for (column in 0 until columns) {
        val left = crop.left + column * block
        var sum = 0
        for (dy in 0 until block) {
          val line = (top + dy) * yPlane.rowStride
          for (dx in 0 until block) sum += yBuffer.get(line + (left + dx) * yPlane.pixelStride).toInt() and 0xFF
        }
        val chromaColumn = (left + block / 2) / 2
        val u = (uBuffer.get(chromaRow * uPlane.rowStride + chromaColumn * uPlane.pixelStride).toInt() and 0xFF) - 128
        val v = (vBuffer.get(chromaRow * vPlane.rowStride + chromaColumn * vPlane.pixelStride).toInt() and 0xFF) - 128
        val luma = sum.toFloat() / (block * block)
        val y = if (isFullRange) luma else (luma - 16) * 255 / 219
        val c = if (isFullRange) 1f else 255f / 224
        val r = (y + vToR * c * v).toInt().coerceIn(0, 255)
        val g = (y - uToG * c * u - vToG * c * v).toInt().coerceIn(0, 255)
        val b = (y + uToB * c * u).toInt().coerceIn(0, 255)
        pixels[row * columns + column] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
      }
    }
    return Bitmap.createBitmap(pixels, columns, rows, Bitmap.Config.ARGB_8888)
  }

  private val decoderName: String? by lazy {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { codec ->
      !codec.isEncoder && MIME in codec.supportedTypes && (codec.name.startsWith("c2.android.") || codec.name.startsWith("OMX.google."))
    }?.name
  }

  private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
  private const val STEP_US = 10_000L
  private const val TIMEOUT_MS = 5_000L
  private val HD = listOf(1.5748f, 0.1873f, 0.4681f, 1.8556f)
  private val SD = listOf(1.402f, 0.3441f, 0.7141f, 1.772f)
}
