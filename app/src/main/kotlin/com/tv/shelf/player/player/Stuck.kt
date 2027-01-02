package com.tv.shelf.player.player

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.CodecParameters
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.video.VideoRendererEventListener
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegAudioRenderer
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegLibrary
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegVideoRenderer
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
    const val ENOUGH_MS = 10_000L
  }
}

/** Notices a decoder that takes everything and never gives a picture back, without an error. The film then mostly does not even start. */
class PictureWatch {
  private var dark = 0

  /** To be called every second while a decoder is at work that has not shown anything yet. Returns true when it is time to give it up. */
  fun tick(shouldShow: Boolean): Boolean {
    if (shouldShow) dark++
    if (dark < DARK_AFTER) return false
    dark = 0
    return true
  }

  /** There is a picture, or another decoder. */
  fun reset() { dark = 0 }

  companion object {
    /** Seconds. Some TVs need two or three for the first picture. */
    const val DARK_AFTER = 7
  }
}

/** What turns the file into picture and sound. [short] is for a button. */
enum class Decoding(val label: String, val short: String) {
  Automatic("Automatic", "Auto"),
  /** As [Hardware], but FFmpeg opens the file. */
  HardwarePlus("HW+", "HW+"),
  Hardware("HW", "HW"),
  Software("SW", "SW");

  private val following get() = entries[(ordinal + 1) % entries.size]
  /**
   * What the next press of the button chooses. [asked] was chosen with it last. Where that did not work the app has gone back
   * to automatic by itself, and then it is the turn of the one after it, not of the same one again.
   */
  fun next(asked: Decoding): Decoding = if (this != Automatic || asked == Automatic) following else asked.following.takeIf { it != this } ?: following

  /** Whether a decoder for the picture may be used. */
  fun allows(isHardware: Boolean, isSoftware: Boolean) = when (this) {
    Automatic -> true
    HardwarePlus, Hardware -> isHardware
    Software -> isSoftware
  }

  /**
   * Whether FFmpeg decodes the picture. By itself it only steps in where the device [canDevice] not do it, or has just failed to.
   * It would take on anything, also a large film that the device plays well although it says that it can't.
   */
  fun usesFfmpeg(canDevice: Boolean, hasDeviceFailed: Boolean) = when (this) {
    Automatic -> hasDeviceFailed || !canDevice
    HardwarePlus, Hardware -> false
    Software -> true
  }
}

/**
 * Remembers which sounds the TV or receiver does not take as they are. Failing once may be bad luck, such as a receiver that is still
 * switching, and must not cost the viewer Dolby for good.
 */
class PassedSounds {
  private val failures = ConcurrentHashMap<String, Int>()
  val hopeless: Set<String> get() = failures.filterValues { it >= 2 }.keys
  fun failed(type: String) { failures[type] = (failures[type] ?: 0) + 1 }
  fun worked(type: String) { failures.remove(type) }
}

/** Lets the viewer choose the kind of decoder. Changes take effect the next time the player is prepared. */
@OptIn(UnstableApi::class)
class ChosenRenderers(private val context: Context) : DefaultRenderersFactory(context) {
  @Volatile var decoding = Decoding.Automatic
  /** For this video the device's decoder is out of the question. */
  @Volatile var hasDeviceFailed = false
  /** Plays films in Dolby Vision as what else is in them, which is HDR10 or HDR10+. */
  @Volatile var leavesOutDolbyVision = false
  /** No longer leaves Dolby and the like to the TV. */
  @Volatile var isSoundStuck = false
  /** What the device says about its decoders for pictures, by name. */
  private val kinds = ConcurrentHashMap<String, Decoding>()
  fun kindOf(decoder: String): Decoding? = if (isFfmpeg(decoder)) Decoding.Software else kinds[decoder]
  /** Whole pictures wait in memory, of a 4K film about 25 MB each. */
  private val isSmall = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem < SMALL_MEMORY
  private val isDecodingAll get() = isSoundStuck || decoding == Decoding.Software

  init {
    // The TV's own decoders first, then FFmpeg for the formats it lacks: often DTS, AC3 and TrueHD, and H.264 with 10 bits.
    setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
    setEnableDecoderFallback(true)
    setMediaCodecSelector { type, isSecure, isTunneling ->
      val all = MediaCodecSelector.DEFAULT.getDecoderInfos(type, isSecure, isTunneling)
      if (MimeTypes.isVideo(type)) all.forEach {
        if (it.hardwareAccelerated) kinds[it.name] = Decoding.Hardware else if (it.softwareOnly) kinds[it.name] = Decoding.Software
      }
      when {
        // Without one for this, the player takes the one for the HEVC that most of these films consist of.
        type == MimeTypes.VIDEO_DOLBY_VISION && leavesOutDolbyVision -> emptyList()
        MimeTypes.isVideo(type) -> all.filter { decoding.allows(it.hardwareAccelerated, it.softwareOnly) }
        // Without one of the device's, FFmpeg gets it.
        (decoding == Decoding.Software || (notPassed + notDecoded).any { isSameSound(it, type) }) && MimeTypes.isAudio(type) && FfmpegLibrary.supportsFormat(type) -> emptyList()
        else -> all
      }
    }
  }

  /** Kinds of sound that this player no longer hands to the TV or receiver as they are, and those that the device's decoder failed at. */
  private val notPassed = ConcurrentHashMap.newKeySet<String>().apply { addAll(passing.hopeless) }
  private val notDecoded = ConcurrentHashMap.newKeySet<String>()

  /** The device could not play a sound, although it says so, as some do about DTS-HD. FFmpeg decodes it then. Returns false if that is no way out. */
  fun leaveSoundToFfmpeg(error: ExoPlaybackException): Boolean {
    val type = error.rendererFormat?.sampleMimeType ?: return false
    if (error.rendererName != "MediaCodecAudioRenderer" || !MimeTypes.isAudio(type) || !FfmpegLibrary.supportsFormat(type)) return false
    return when (error.errorCode) {
      PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED, PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> notPassed.add(type).also { if (it) passing.failed(type) }
      in 4000..4999 -> notDecoded.add(type)
      else -> false
    }
  }

  /** The TV or receiver plays this sound as it is. */
  fun soundPasses(format: Format?) { format?.sampleMimeType?.let(passing::worked) }

  /** Whether this picture is in Dolby Vision that the device can show, and could as well be played without. */
  fun hasBoth(format: Format?): Boolean = format?.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION && MediaCodecUtil.getAlternativeCodecMimeType(format) != null && try {
    MediaCodecSelector.DEFAULT.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false).isNotEmpty()
  } catch (_: MediaCodecUtil.DecoderQueryException) {
    false
  }

  /** Whether FFmpeg could decode this picture here at all. */
  fun canFfmpeg(format: Format) = format.cryptoType == C.CRYPTO_TYPE_NONE && MimeTypes.isVideo(format.sampleMimeType) && FfmpegLibrary.supportsFormat(format.sampleMimeType!!) && !isTooLarge(format)
  private fun isTooLarge(format: Format) = isSmall && format.width.toLong() * format.height > LARGEST_IF_SMALL

  /**
   * Asks for the kind of format only. What devices say about sizes is often too modest. Some know 10 bits without mentioning HDR,
   * or mention no kinds at all.
   */
  private fun canDevice(format: Format) = try {
    val plain = format.buildUpon().setColorInfo(null).build()
    MediaCodecSelector.DEFAULT.getDecoderInfos(format.sampleMimeType!!, false, false)
      .any { it.profileLevels.isEmpty() || it.isFormatFunctionallySupported(context, format) || it.isFormatFunctionallySupported(context, plain) }
  } catch (_: MediaCodecUtil.DecoderQueryException) {
    true
  }

  override fun buildVideoRenderers(
    context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
    eventHandler: Handler, eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>,
  ) {
    // The first one that can play a format gets it, so this one has to say no to what is not meant for it.
    val ffmpeg = FfmpegVideoRenderer(allowedVideoJoiningTimeMs, eventHandler, WithShape(eventListener), MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
    val able = ffmpeg.capabilities
    val choosy = object : RendererCapabilities {
      override fun getName() = able.name
      override fun getTrackType() = able.trackType
      override fun supportsMixedMimeTypeAdaptation() = able.supportsMixedMimeTypeAdaptation()
      override fun setListener(listener: RendererCapabilities.Listener) = able.setListener(listener)
      override fun clearListener() = able.clearListener()
      override fun supportsFormat(format: Format) =
        if (canFfmpeg(format) && decoding.usesFfmpeg(canDevice(format), hasDeviceFailed)) able.supportsFormat(format)
        else RendererCapabilities.create(if (MimeTypes.isVideo(format.sampleMimeType)) C.FORMAT_UNSUPPORTED_SUBTYPE else C.FORMAT_UNSUPPORTED_TYPE)
    }
    out += object : ForwardingRenderer(ffmpeg) { override fun getCapabilities() = choosy }
    super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
  }

  override fun buildAudioRenderers(
    context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
    audioSink: AudioSink, eventHandler: Handler, eventListener: AudioRendererEventListener, out: ArrayList<Renderer>,
  ) {
    super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out)
    out += FfmpegAudioRenderer(eventHandler, eventListener, audioSink)
  }

  override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? {
    val sink = super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams) ?: return null
    return object : ForwardingAudioSink(sink) {
      private fun isRefused(format: Format) = format.sampleMimeType != MimeTypes.AUDIO_RAW && (isDecodingAll || format.sampleMimeType?.let { it in notPassed } == true)
      override fun supportsFormat(format: Format) = !isRefused(format) && super.supportsFormat(format)
      override fun getFormatSupport(format: Format) = if (isRefused(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)
    }
  }
  companion object {
    /** Bytes. TVs with 2 GB have a little less than that, and those with 3 GB a little less than 3. */
    private const val SMALL_MEMORY = 2_500_000_000L
    private const val LARGEST_IF_SMALL = 1920 * 1088
    /** For as long as the app runs: with another receiver it may be different. */
    private val passing = PassedSounds()
    /** A device that has no decoder for the one may offer that for the other, which leaves out the better part of the sound. */
    fun isSameSound(one: String, other: String) = one == other || listOf("audio/vnd.dts", "audio/eac3").any { one.startsWith(it) && other.startsWith(it) }
    fun isFfmpeg(decoder: String) = decoder.startsWith("ffmpeg", ignoreCase = true)
    fun isFfmpeg(error: ExoPlaybackException) = error.rendererName == "FfmpegVideoRenderer"
  }
}

/** FFmpeg's renderer forgets that the pixels of some videos are not square, such as those of a DVD. */
@OptIn(UnstableApi::class)
private class WithShape(private val to: VideoRendererEventListener) : VideoRendererEventListener {
  private var ratio = 1f

  override fun onVideoInputFormatChanged(format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
    ratio = if (format.rotationDegrees % 180 == 0) format.pixelWidthHeightRatio else 1 / format.pixelWidthHeightRatio
    to.onVideoInputFormatChanged(format, decoderReuseEvaluation)
  }
  override fun onVideoSizeChanged(videoSize: VideoSize) = to.onVideoSizeChanged(VideoSize(videoSize.width, videoSize.height, ratio))

  // Kotlin does not hand on by itself what has a default in Java.
  override fun onVideoEnabled(counters: DecoderCounters) = to.onVideoEnabled(counters)
  override fun onVideoDecoderInitialized(decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) = to.onVideoDecoderInitialized(decoderName, initializedTimestampMs, initializationDurationMs)
  override fun onDroppedFrames(count: Int, elapsedMs: Long) = to.onDroppedFrames(count, elapsedMs)
  override fun onVideoFrameProcessingOffset(totalProcessingOffsetUs: Long, frameCount: Int) = to.onVideoFrameProcessingOffset(totalProcessingOffsetUs, frameCount)
  override fun onRenderedFirstFrame(output: Any, renderTimeMs: Long) = to.onRenderedFirstFrame(output, renderTimeMs)
  override fun onVideoDecoderReleased(decoderName: String) = to.onVideoDecoderReleased(decoderName)
  override fun onVideoDisabled(counters: DecoderCounters) = to.onVideoDisabled(counters)
  override fun onVideoCodecError(videoCodecError: Exception) = to.onVideoCodecError(videoCodecError)
  override fun onVideoCodecParametersChanged(codecParameters: CodecParameters) = to.onVideoCodecParametersChanged(codecParameters)
}
