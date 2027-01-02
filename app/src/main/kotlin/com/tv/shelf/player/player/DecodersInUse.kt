package com.tv.shelf.player.player

import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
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
  /** FFmpeg takes the file apart, not the player. */
  var isOpenedByApp by mutableStateOf(false)

  val isPictureByApp get() = picture?.let(ChosenRenderers::isFfmpeg) == true

  /** For the button: the choice, and what came of it where that is not the same. */
  fun short(chosen: Decoding): String {
    val kind = pictureKind.takeIf { picture != null }.let { if (it == Decoding.Hardware && isOpenedByApp) Decoding.HardwarePlus else it }
    return if (kind == null || kind == chosen) chosen.short else "${chosen.short}: ${kind.short}"
  }

  /** For the menu, in full. */
  val details: String get() {
    val picture = picture
    val sound = sound
    val pictureText = if (picture == null) "none yet" else if (ChosenRenderers.isFfmpeg(picture)) "by the app, FFmpeg" else listOfNotNull(pictureKind?.let { if (it == Decoding.Software) "software" else "hardware" }, picture).joinToString(", ")
    val soundText = when {
      isSoundPassedOn -> "by the TV or receiver"
      sound == null -> "none needed"
      sound.contains("ffmpeg", ignoreCase = true) -> "by the app, FFmpeg"
      else -> "by the device, $sound"
    }
    return (if (isOpenedByApp) "File: opened by the app, FFmpeg\n" else "") + "Picture: $pictureText\nSound: $soundText"
  }
}

/** Keeps [inUse] up to date. [kindOf] knows the kind of a decoder by its name. */
@OptIn(UnstableApi::class)
class DecoderListener(private val inUse: DecodersInUse, private val kindOf: (String) -> Decoding?) : AnalyticsListener {
  // When one decoder follows another, the new one may come before the old one goes.
  private var picture: DecoderCounters? = null
  private var sound: DecoderCounters? = null

  override fun onVideoEnabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) { picture = decoderCounters }
  override fun onAudioEnabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) { sound = decoderCounters }

  override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
    showPicture(decoderName)
  }

  private fun showPicture(decoder: String) {
    inUse.picture = decoder
    inUse.pictureKind = kindOf(decoder)
  }

  // After a jump to another video the same decoder may go on. Nobody says that it starts, only that it takes the new format.
  override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
    if (decoderReuseEvaluation != null && decoderReuseEvaluation.result != DecoderReuseEvaluation.REUSE_RESULT_NO) showPicture(decoderReuseEvaluation.decoderName)
  }

  override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
    if (decoderReuseEvaluation != null && decoderReuseEvaluation.result != DecoderReuseEvaluation.REUSE_RESULT_NO) inUse.sound = decoderReuseEvaluation.decoderName
  }

  override fun onVideoDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
    if (decoderCounters !== picture) return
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
    if (decoderCounters !== sound) return
    inUse.sound = null
    inUse.isSoundPassedOn = false
  }
}
