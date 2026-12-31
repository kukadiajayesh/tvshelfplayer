package com.tv.shelf.player.player

import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink

/** What really decodes the video now, whatever was chosen. */
class DecodersInUse {
  /** The names Android or FFmpeg has for them. Null while there is none. */
  var picture by mutableStateOf<String?>(null)
  var sound by mutableStateOf<String?>(null)
  /** The sound goes to the TV or receiver as it is in the file, such as Dolby. */
  var isSoundPassedOn by mutableStateOf(false)
  /** Which kind the one for the picture is. Null if the device does not say. */
  var pictureKind by mutableStateOf<Decoding?>(null)

  /** For the button: the choice, and what came of it where that is not the same. */
  fun short(chosen: Decoding): String {
    val kind = pictureKind.takeIf { picture != null }
    return if (kind == null || kind == chosen) chosen.short else "${chosen.short}: ${kind.short}"
  }

  /** For the menu, in full. */
  val details: String get() {
    val picture = picture
    val sound = sound
    val pictureText = if (picture == null) "none yet" else listOfNotNull(pictureKind?.label?.lowercase(), picture).joinToString(", ")
    val soundText = when {
      isSoundPassedOn -> "by the TV or receiver"
      sound == null -> "none needed"
      sound.contains("ffmpeg", ignoreCase = true) -> "by the app, FFmpeg"
      else -> "by the device, $sound"
    }
    return "Picture: $pictureText\nSound: $soundText"
  }
}

/** Keeps [inUse] up to date. [kindOf] knows the kind of a decoder by its name. */
@OptIn(UnstableApi::class)
class DecoderListener(private val inUse: DecodersInUse, private val kindOf: (String) -> Decoding?) : AnalyticsListener {
  override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
    inUse.picture = decoderName
    inUse.pictureKind = kindOf(decoderName)
  }

  override fun onVideoDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
    inUse.picture = null
    inUse.pictureKind = null
  }

  override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
    inUse.sound = decoderName
  }

  override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
    inUse.isSoundPassedOn = !Util.isEncodingLinearPcm(audioTrackConfig.encoding)
  }

  override fun onAudioDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
    inUse.sound = null
    inUse.isSoundPassedOn = false
  }
}
