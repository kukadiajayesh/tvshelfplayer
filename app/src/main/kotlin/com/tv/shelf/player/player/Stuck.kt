package com.tv.shelf.player.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink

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

/** Can stop leaving Dolby and the like to the TV, and decode it in the app instead. Takes effect the next time the player is prepared. */
@OptIn(UnstableApi::class)
class SoundRenderers(context: Context) : DefaultRenderersFactory(context) {
  @Volatile var isDecodingAll = false

  override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? {
    val sink = super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams) ?: return null
    return object : ForwardingAudioSink(sink) {
      private fun isLeftToTv(format: Format) = format.sampleMimeType != MimeTypes.AUDIO_RAW
      override fun supportsFormat(format: Format) = !(isDecodingAll && isLeftToTv(format)) && super.supportsFormat(format)
      override fun getFormatSupport(format: Format) = if (isDecodingAll && isLeftToTv(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)
    }
  }
}
