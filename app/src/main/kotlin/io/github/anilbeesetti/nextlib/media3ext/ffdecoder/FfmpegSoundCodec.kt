// The decoder can only be seen from inside this package.
package io.github.anilbeesetti.nextlib.media3ext.ffdecoder

import android.media.MediaCodec
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import androidx.media3.transformer.Codec
import androidx.media3.transformer.ExportException
import java.nio.ByteBuffer

/** Lets FFmpeg decode the sound of a video that is converted. Few phones can do that by themselves for Dolby and DTS. */
@OptIn(UnstableApi::class)
class FfmpegSoundCodec(private val format: Format) : Codec {
  private val decoder = translated { FfmpegAudioDecoder(format, BUFFERS, BUFFERS, maxOf(format.maxInputSize, LARGEST_PIECE), /* outputFloat = */ false) }
  private var input: DecoderInputBuffer? = null
  private var output: SimpleDecoderOutputBuffer? = null
  private var hasAllInput = false
  private var isDone = false
  private var outputFormat: Format? = null
  private val info = MediaCodec.BufferInfo()

  override fun getConfigurationFormat() = format
  override fun getInputFormat() = format
  override fun getName(): String = decoder.name
  override fun getInputSurface(): Surface = throw UnsupportedOperationException()
  override fun signalEndOfInputStream() = throw UnsupportedOperationException()

  override fun maybeDequeueInputBuffer(inputBuffer: DecoderInputBuffer): Boolean {
    if (hasAllInput) return false
    val next = input ?: translated { decoder.dequeueInputBuffer() } ?: return false
    input = next
    next.data!!.clear()
    // Both share the same memory, so nothing has to be copied.
    inputBuffer.data = next.data
    return true
  }

  override fun queueInputBuffer(inputBuffer: DecoderInputBuffer) {
    val next = checkNotNull(input)
    input = null
    next.format = format
    next.timeUs = inputBuffer.timeUs
    if (inputBuffer.isEndOfStream) {
      hasAllInput = true
      next.addFlag(C.BUFFER_FLAG_END_OF_STREAM)
    }
    inputBuffer.data = null
    translated { decoder.queueInputBuffer(next) }
  }

  private fun hasOutput(): Boolean {
    if (output != null) return true
    if (isDone) return false
    val next = translated { decoder.dequeueOutputBuffer() } ?: return false
    if (next.isEndOfStream) {
      next.release()
      isDone = true
      return false
    }
    if (outputFormat == null) outputFormat = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setChannelCount(decoder.channelCount).setSampleRate(decoder.sampleRate).setPcmEncoding(decoder.encoding).build()
    output = next
    return true
  }

  override fun getOutputFormat(): Format? {
    hasOutput()
    return outputFormat
  }
  override fun getOutputBuffer(): ByteBuffer? = if (hasOutput()) output!!.data else null
  override fun getOutputBufferInfo(): MediaCodec.BufferInfo? = if (hasOutput()) info.apply { set(output!!.data!!.position(), output!!.data!!.remaining(), output!!.timeUs, 0) } else null
  override fun releaseOutputBuffer(render: Boolean) {
    output?.release()
    output = null
  }
  override fun releaseOutputBuffer(renderPresentationTimeUs: Long) = releaseOutputBuffer(false)
  override fun isEnded(): Boolean = !hasOutput() && isDone
  override fun release() = decoder.release()

  private inline fun <T> translated(block: () -> T): T = try {
    block()
  } catch (e: FfmpegDecoderException) {
    throw ExportException.createForCodec(e, ExportException.ERROR_CODE_DECODING_FAILED, ExportException.CodecInfo(format.toString(), /* isVideo = */ false, /* isDecoder = */ true, "ffmpeg"))
  }

  companion object {
    private const val BUFFERS = 16
    private const val LARGEST_PIECE = 128 * 1024
    fun canDecode(format: Format) = FfmpegLibrary.isAvailable() && format.sampleMimeType?.let(FfmpegLibrary::supportsFormat) == true
  }
}
