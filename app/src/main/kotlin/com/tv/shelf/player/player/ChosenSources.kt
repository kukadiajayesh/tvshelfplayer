package com.tv.shelf.player.player

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LazySubtitles
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegOpener

/** Opens the files of the videos: the player itself, or FFmpeg for the one video with the id [withFfmpeg]. */
@OptIn(UnstableApi::class)
class ChosenSources(private val files: DataSource.Factory) : MediaSource.Factory {
  /** Counts for videos that are given to the player after this. */
  var withFfmpeg: String? = null
  private val usual = DefaultMediaSourceFactory(files)
  private val ffmpeg = FfmpegOpener.sources(files)
  private val parsers = DefaultSubtitleParserFactory()

  override fun createMediaSource(mediaItem: MediaItem): MediaSource {
    if (mediaItem.mediaId != withFfmpeg) return usual.createMediaSource(mediaItem)
    val video = ffmpeg.createMediaSource(mediaItem)
    // Files beside the video. FFmpeg does not know of them.
    val subtitles = mediaItem.localConfiguration?.subtitleConfigurations.orEmpty().map { subtitle ->
      val format = Format.Builder().setId(subtitle.id).setSampleMimeType(subtitle.mimeType).setLanguage(subtitle.language).setLabel(subtitle.label)
        .setSelectionFlags(subtitle.selectionFlags).setRoleFlags(subtitle.roleFlags).build()
      LazySubtitles.of(files, parsers, format, subtitle.uri)
    }
    return if (subtitles.isEmpty()) video else MergingMediaSource(video, *subtitles.toTypedArray())
  }

  override fun getSupportedTypes() = usual.supportedTypes
  override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = apply { usual.setDrmSessionManagerProvider(provider) }
  override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = apply { usual.setLoadErrorHandlingPolicy(policy) }
}
