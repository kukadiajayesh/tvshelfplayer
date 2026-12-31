package com.tv.shelf.player.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import java.util.concurrent.ConcurrentHashMap

/**
 * Notices a video that stands still although there is plenty to play. The picture waits for the sound, and the Dolby
 * driver of some TVs stays paused for good when the sound starts anew several times in a row.
 */
class StuckWatch {
  private var lastPosition = -1L
  private var still = 0
  private var moving = 0
  private var attempts = 0

  /** To be called every second. Returns which attempt to get it going again is due, from 1 to [MAX_ATTEMPTS], or 0. */
  fun tick(shouldPlay: Boolean, positionMs: Long, bufferedMs: Long): Int {
    val isStill = shouldPlay && positionMs == lastPosition && bufferedMs >= ENOUGH_MS
    if (shouldPlay && positionMs != lastPosition) moving++ else moving = 0
    lastPosition = positionMs
    if (moving >= FINE_AFTER) attempts = 0
    still = if (isStill) still + 1 else 0
    if (still < STUCK_AFTER || attempts >= MAX_ATTEMPTS) return 0
    still = 0
    return ++attempts
  }

  companion object {
    const val MAX_ATTEMPTS = 3
    /** Seconds. Starting after a jump takes one or two on a slow TV. */
    const val STUCK_AFTER = 4
    private const val FINE_AFTER = 30
    /** With less than this it may just be waiting for the network. */
    private const val ENOUGH_MS = 10_000L
  }
}

/** What turns the file into picture and sound. [short] is for a button. */
enum class Decoding(val label: String, val short: String) {
  Automatic("Automatic", "Auto"),
  Hardware("Hardware", "HW"),
  Software("Software", "SW");

  /** Whether a decoder for the picture may be used. */
  fun allows(isHardware: Boolean, isSoftware: Boolean) = when (this) {
    Automatic -> true
    Hardware -> isHardware
    Software -> isSoftware
  }
}

/** Lets the viewer choose the kind of decoder. Changes take effect the next time the player is prepared. */
@OptIn(UnstableApi::class)
class ChosenRenderers(context: Context) : DefaultRenderersFactory(context) {
  @Volatile var decoding = Decoding.Automatic
  /** No longer leaves Dolby and the like to the TV. */
  @Volatile var isSoundStuck = false
  /** What the device says about its decoders for pictures, by name. */
  private val kinds = ConcurrentHashMap<String, Decoding>()
  fun kindOf(decoder: String): Decoding? = kinds[decoder]
  private val isDecodingAll get() = isSoundStuck || decoding == Decoding.Software

  init {
    // The TV's own decoders first, then FFmpeg for the audio formats it lacks (often DTS, AC3, TrueHD).
    setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
    setEnableDecoderFallback(true)
    setMediaCodecSelector { type, isSecure, isTunneling ->
      val all = MediaCodecSelector.DEFAULT.getDecoderInfos(type, isSecure, isTunneling)
      if (MimeTypes.isVideo(type)) all.forEach {
        if (it.hardwareAccelerated) kinds[it.name] = Decoding.Hardware else if (it.softwareOnly) kinds[it.name] = Decoding.Software
      }
      when {
        MimeTypes.isVideo(type) -> all.filter { decoding.allows(it.hardwareAccelerated, it.softwareOnly) }
        // Without one of the device's, FFmpeg gets it.
        decoding == Decoding.Software && MimeTypes.isAudio(type) && FfmpegLibrary.supportsFormat(type) -> emptyList()
        else -> all
      }
    }
  }

  override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? {
    val sink = super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams) ?: return null
    return object : ForwardingAudioSink(sink) {
      private fun isLeftToTv(format: Format) = format.sampleMimeType != MimeTypes.AUDIO_RAW
      override fun supportsFormat(format: Format) = !(isDecodingAll && isLeftToTv(format)) && super.supportsFormat(format)
      override fun getFormatSupport(format: Format) = if (isDecodingAll && isLeftToTv(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)
    }
  }
}
