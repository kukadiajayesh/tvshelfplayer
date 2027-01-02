// In this package: loading only what somebody chose is not open to others.
package androidx.media3.exoplayer.source;

import android.net.Uri;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.text.SubtitleExtractor;
import androidx.media3.extractor.text.SubtitleParser;

/** Subtitles in a file beside the video, as the player's own factory makes them. Without this, one that is gone would stop the video. */
@UnstableApi
public final class LazySubtitles {
  private LazySubtitles() {}

  public static MediaSource of(DataSource.Factory files, SubtitleParser.Factory parsers, Format format, Uri uri) {
    Format cues = format.buildUpon().setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES).setCodecs(format.sampleMimeType)
        .setCueReplacementBehavior(parsers.getCueReplacementBehavior(format)).build();
    return new ProgressiveMediaSource.Factory(files, () -> new Extractor[] {new SubtitleExtractor(parsers.create(format), null)})
        .enableLazyLoadingWithSingleTrack(SubtitleExtractor.TRACK_ID, cues)
        .createMediaSource(MediaItem.fromUri(uri));
  }
}
