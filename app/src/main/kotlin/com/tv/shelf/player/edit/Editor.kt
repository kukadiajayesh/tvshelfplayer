package com.tv.shelf.player.edit

import android.content.Context
import android.media.metrics.LogSessionId
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4OrientationData
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.decoder.ffmpeg.FfmpegSoundCodec
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.Muxer
import androidx.media3.muxer.MuxerUtil
import androidx.media3.muxer.SeekableMuxerOutput
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.files.NotPossible
import com.tv.shelf.player.player.VideoDataSource
import com.tv.shelf.player.smb.apiStatus
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Makes new videos out of others. Everything is read from where it is and written to where it goes, piece by piece, so the
 * device needs no room for it. What does not have to change is only copied, which is quick and loses nothing. All calls block.
 * [onProgress] gets how much is done, from 0 to 1 or null, and may throw to stop.
 */
@OptIn(UnstableApi::class)
class Editor(private val context: Context, sources: DataSource.Factory) {
  private val mediaSources = DefaultMediaSourceFactory(sources)
  private val bitmaps = DataSourceBitmapLoader.Builder(context).build()

  /** A video with what is known about its picture and sound. */
  class Source(val video: Video, val facts: Facts, internal val picture: Format?, internal val sound: Format?)

  // The new one is in a library of its own, which is not finished yet.
  @Suppress("DEPRECATION")
  fun look(video: Video): Source = try {
    androidx.media3.exoplayer.MetadataRetriever.Builder(context, itemOf(video)).setMediaSourceFactory(mediaSources).build().use { retriever ->
      val groups = retriever.retrieveTrackGroups()
      val duration = retriever.retrieveDurationUs()
      val formats = groups.get(LONGEST_LOOK_S, TimeUnit.SECONDS).let { all -> (0 until all.length).map { all[it].getFormat(0) } }
      val picture = formats.firstOrNull { MimeTypes.isVideo(it.sampleMimeType) }
      val sound = formats.firstOrNull { MimeTypes.isAudio(it.sampleMimeType) }
      if (picture == null && sound == null) throw NotPossible("There is neither picture nor sound in this file.")
      val ms = duration.get(LONGEST_LOOK_S, TimeUnit.SECONDS).let { if (it == C.TIME_UNSET) 0 else it / 1000 }
      Source(
        video,
        Facts(
          ms, picture?.sampleMimeType, picture?.width ?: 0, picture?.height ?: 0, picture?.frameRate ?: 0f, sound?.sampleMimeType, sound?.channelCount ?: 0,
          ColorInfo.isTransferHdr(picture?.colorInfo), if (ms > 0) video.sizeBytes * 8000 / ms else 0,
        ),
        picture, sound,
      )
    }
  } catch (e: ExecutionException) {
    throw if (e.apiStatus() != null) IOException(e) else NotPossible("This file can't be read as a video.")
  } catch (_: java.util.concurrent.TimeoutException) {
    throw IOException("No answer")
  }

  /** Returns what the viewer should know about the result, or null. */
  fun convert(source: Source, to: Edit.Convert, output: SeekableMuxerOutput, onProgress: (Float?) -> Unit): String? {
    val facts = source.facts
    val isNew = facts.needsNewPicture(to)
    val height = to.size.height?.takeIf { facts.height > it }
    val effects = if (height != null) listOf<Effect>(Presentation.createForHeight(height)) else emptyList()
    val item = EditedMediaItem.Builder(itemOf(source.video)).setEffects(Effects(emptyList(), effects)).build()
    val scale = if (height != null) height.toFloat() / facts.height else 1f
    val settings = VideoEncoderSettings.Builder().setBitrate(bitrateFor(to.coding, (facts.width * scale).toInt(), (facts.height * scale).toInt(), facts)).build()
    val result = export(Composition.Builder(sequence(listOf(item), source)).setHdrMode(hdrMode(isNew)).build(), output, onProgress) {
      setVideoMimeType(to.coding.mime).setAudioMimeType(MimeTypes.AUDIO_AAC)
      if (isNew) setEncoderFactory(DefaultEncoderFactory.Builder(context).setRequestedVideoEncoderSettings(settings).build())
    }
    return if (isNew && result.videoMimeType != to.coding.mime) "This device can't make ${to.coding.label}, so it became ${nameOf(result.videoMimeType)}." else null
  }

  fun sound(source: Source, output: SeekableMuxerOutput, onProgress: (Float?) -> Unit) {
    if (source.sound == null) throw NotPossible("This video has no sound.")
    val item = EditedMediaItem.Builder(itemOf(source.video)).setRemoveVideo(true).build()
    export(Composition.Builder(EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItem(item).build()).build(), output, onProgress) { setAudioMimeType(MimeTypes.AUDIO_AAC) }
  }

  /** One [part] of it. It begins at the last place before that where a picture is complete, so nothing has to be made anew. */
  fun part(source: Source, part: LongRange, output: SeekableMuxerOutput, onProgress: (Float?) -> Unit) {
    val end = part.last.takeIf { it < source.facts.durationMs } ?: C.TIME_END_OF_SOURCE
    val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(part.first).setEndPositionMs(end).setStartsAtKeyFrame(true).build()
    val item = EditedMediaItem.Builder(itemOf(source.video).buildUpon().setClippingConfiguration(clip).build()).build()
    export(Composition.Builder(sequence(listOf(item), source)).build(), output, onProgress)
  }

  fun clean(source: Source, how: Edit.Clean, output: SeekableMuxerOutput, onProgress: (Float?) -> Unit) {
    val hasPicture = how.picture && source.picture != null
    val sound = if (how.sound && source.sound != null) listOf<AudioProcessor>(SoundNoise()) else emptyList()
    val item = EditedMediaItem.Builder(itemOf(source.video)).setEffects(Effects(sound, if (hasPicture) listOf<Effect>(PictureNoise(how.strength)) else emptyList())).build()
    val facts = source.facts
    val coding = Coding.entries.firstOrNull { it.mime == facts.video } ?: Coding.H264
    export(Composition.Builder(sequence(listOf(item), source)).setHdrMode(hdrMode(hasPicture)).build(), output, onProgress) {
      if (hasPicture) setVideoMimeType(coding.mime).setEncoderFactory(
        DefaultEncoderFactory.Builder(context).setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrateFor(coding, facts.width, facts.height, facts)).build()).build()
      )
    }
  }

  /** Whether they are alike enough to be put one after the other as they are, such as the parts of one video. */
  fun canJoinAsIs(all: List<Source>) = all.map { it.picture?.run { listOf(sampleMimeType, width, height, rotationDegrees, colorInfo, initializationData.map { bytes -> bytes.toList() }) } }.distinct().size == 1 &&
    all.map { it.sound?.run { listOf(sampleMimeType, sampleRate, channelCount, initializationData.map { bytes -> bytes.toList() }) } }.distinct().size == 1 &&
    all.first().run { picture?.sampleMimeType in Mp4Muxer.SUPPORTED_VIDEO_SAMPLE_MIME_TYPES && (sound == null || sound.sampleMimeType in Mp4Muxer.SUPPORTED_AUDIO_SAMPLE_MIME_TYPES) }

  /** All of them in one. If they differ, the first decides how large the picture is, and the others get black bars. */
  fun join(all: List<Source>, output: SeekableMuxerOutput, onProgress: (Float?) -> Unit) {
    val isAsIs = canJoinAsIs(all)
    if (!isAsIs && all.any { it.picture == null }) throw NotPossible("“${all.first { it.picture == null }.video.path.substringAfterLast('\\')}” has no picture.")
    val first = all.first().facts
    val items = all.map { source ->
      EditedMediaItem.Builder(itemOf(source.video)).apply {
        // Encoders want even numbers.
        if (!isAsIs) setEffects(Effects(listOf(toStereo()), listOf(Presentation.createForWidthAndHeight(first.width / 2 * 2, first.height / 2 * 2, Presentation.LAYOUT_SCALE_TO_FIT))))
      }.build()
    }
    export(Composition.Builder(sequence(items, *all.toTypedArray())).setHdrMode(hdrMode(!isAsIs)).setTransmuxVideo(isAsIs).setTransmuxAudio(isAsIs && all.first().sound != null).build(), output, onProgress) {
      if (!isAsIs) {
        val settings = VideoEncoderSettings.Builder().setBitrate(bitrateFor(Coding.H264, first.width, first.height, first.copy(bitsPerSecond = 0))).build()
        setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC).setEncoderFactory(DefaultEncoderFactory.Builder(context).setRequestedVideoEncoderSettings(settings).build())
      }
    }
  }

  /** With a picture and sound if any of [sources] has them. Where one of them has no sound, there is silence. */
  private fun sequence(items: List<EditedMediaItem>, vararg sources: Source) = EditedMediaItemSequence.Builder(
    setOfNotNull(C.TRACK_TYPE_VIDEO.takeIf { sources.any { it.picture != null } }, C.TRACK_TYPE_AUDIO.takeIf { sources.any { it.sound != null } })
  ).addItems(items).build()

  private fun toStereo() = ChannelMixingAudioProcessor().apply { for (channels in 1..8) runCatching { putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(channels, 2)) } }

  /** Few encoders can make a new HDR picture, and hardly any effect can work on one. A picture that is only copied stays as it is. */
  private fun hdrMode(isNew: Boolean) = if (isNew) Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL else Composition.HDR_MODE_KEEP_HDR

  private fun itemOf(video: Video) = MediaItem.fromUri(VideoDataSource.uri(video, video.path))

  private fun export(composition: Composition, output: SeekableMuxerOutput, onProgress: (Float?) -> Unit, tune: Transformer.Builder.() -> Unit = {}): ExportResult {
    // It wants all calls on one thread that can wait for messages.
    val thread = HandlerThread("editor").apply { start() }
    val handler = Handler(thread.looper)
    val answers = LinkedBlockingQueue<Any>()
    var transformer: Transformer? = null
    val listener = object : Transformer.Listener {
      override fun onCompleted(composition: Composition, exportResult: ExportResult) { answers += exportResult }
      override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) { answers += exportException }
    }
    try {
      handler.post {
        try {
          transformer = Transformer.Builder(context)
            .setLooper(thread.looper)
            .setAssetLoaderFactory(DefaultAssetLoaderFactory(context, Decoders(context), Clock.DEFAULT, mediaSources, bitmaps))
            .setMuxerFactory(Into(output))
            // A slow PC or a slow device is no reason to give up.
            .setMaxDelayBetweenMuxerSamplesMs(120_000)
            .addListener(listener).apply(tune).build().also { it.start(composition, "video.mp4") }
        } catch (e: RuntimeException) {
          answers += e
        }
      }
      while (true) {
        when (val answer = answers.poll(400, TimeUnit.MILLISECONDS)) {
          is ExportResult -> return answer
          is ExportException -> throw explain(answer)
          is Exception -> throw NotPossible("This can't be done with this video.").apply { initCause(answer) }
        }
        val progress = LinkedBlockingQueue<Float>()
        handler.post {
          val holder = ProgressHolder()
          progress += if (transformer?.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) holder.progress / 100f else -1f
        }
        onProgress(progress.poll(2, TimeUnit.SECONDS)?.takeIf { it >= 0 })
      }
    } finally {
      // Also when somebody stopped it. The output may only be closed once nothing writes to it any more.
      handler.post {
        runCatching { transformer?.cancel() }
        thread.quitSafely()
      }
      thread.join(10_000)
    }
  }

  private fun explain(e: ExportException): IOException {
    Log.w("Editor", e)
    // The PC itself said why.
    if (e.apiStatus() != null) return IOException(e)
    val part = if (e.codecInfo?.isVideo == false) "sound" else "picture"
    return when (e.errorCode) {
      in 2000..2999 -> IOException(e)
      in 3000..3999 -> NotPossible("This device can't read the $part of this video.")
      in 4000..4999 -> NotPossible("This device can't make a new $part like this. Try H.264 or a smaller picture.")
      ExportException.ERROR_CODE_MUXING_TIMEOUT -> NotPossible("It came to a standstill. Try again, or with a smaller picture.")
      else -> NotPossible("This can't be done with this video (${e.errorCodeName}).")
    }.apply { if (cause == null) runCatching { initCause(e) } }
  }

  /** The device's own decoders, and FFmpeg for sound that it has none for. */
  private class Decoders(context: Context) : Codec.DecoderFactory {
    private val own = DefaultDecoderFactory.Builder(context).setEnableDecoderFallback(true).build()
    override fun createForAudioDecoding(format: Format, logSessionId: LogSessionId?): Codec = try {
      own.createForAudioDecoding(format, logSessionId)
    } catch (e: ExportException) {
      if (!FfmpegSoundCodec.canDecode(format)) throw e
      FfmpegSoundCodec(format)
    }
    override fun createForVideoDecoding(format: Format, outputSurface: Surface, requestSdrToneMapping: Boolean, logSessionId: LogSessionId?): Codec =
      own.createForVideoDecoding(format, outputSurface, requestSdrToneMapping, logSessionId)
  }

  /** Writes an MP4 file to wherever [output] leads. */
  private class Into(private val output: SeekableMuxerOutput) : Muxer.Factory {
    override fun create(path: String): Muxer {
      val file = Mp4Muxer.Builder(output).build()
      return object : Muxer by file {
        override fun addTrack(format: Format): Int {
          // How a phone was held.
          if (MimeTypes.isVideo(format.sampleMimeType)) file.addMetadataEntry(Mp4OrientationData(format.rotationDegrees))
          return file.addTrack(format)
        }
        // Other formats keep things about a video that have no place in this one, such as the title in an MKV file.
        override fun addMetadataEntry(metadataEntry: Metadata.Entry) { if (MuxerUtil.isMetadataSupported(metadataEntry)) file.addMetadataEntry(metadataEntry) }
      }
    }
    override fun getSupportedSampleMimeTypes(trackType: Int): ImmutableList<String> = when (trackType) {
      C.TRACK_TYPE_VIDEO -> Mp4Muxer.SUPPORTED_VIDEO_SAMPLE_MIME_TYPES
      C.TRACK_TYPE_AUDIO -> Mp4Muxer.SUPPORTED_AUDIO_SAMPLE_MIME_TYPES
      else -> ImmutableList.of()
    }
  }

  companion object {
    private const val LONGEST_LOOK_S = 40L

    /** What people call a coding. */
    fun nameOf(mime: String?): String? = when (mime) {
      null -> null
      MimeTypes.VIDEO_H264 -> "H.264"
      MimeTypes.VIDEO_H265 -> "H.265"
      MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
      MimeTypes.VIDEO_MP4V -> "MPEG-4"
      MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
      MimeTypes.AUDIO_AAC -> "AAC"
      MimeTypes.AUDIO_AC3 -> "Dolby Digital"
      MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital Plus"
      MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
      MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
      MimeTypes.AUDIO_MPEG -> "MP3"
      else -> mime.substringAfter('/').removePrefix("x-").uppercase()
    }
  }
}
