// In Java, and in this package: Kotlin hides what the library keeps to itself.
package io.github.anilbeesetti.nextlib.media3ext.ffdecoder;

import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.media3.common.C;
import androidx.media3.common.DataReader;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.ParserException;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.source.ProgressiveMediaExtractor;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.extractor.AacUtil;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.ForwardingExtractorOutput;
import androidx.media3.extractor.ForwardingTrackOutput;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleParser;
import androidx.media3.extractor.text.SubtitleTranscodingExtractorOutput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Lets FFmpeg take a file apart instead of the player. The library can do that too, but leaves styled subtitles to a renderer
 * of its own, and takes a lost connection for a broken file.
 */
@UnstableApi
public final class FfmpegOpener implements ProgressiveMediaExtractor {
  /** The file could not be read on. Nothing is wrong with it. */
  public static final class InputLost extends IOException {
    InputLost(IOException cause) { super(cause); }
  }

  /** What the lines of styled subtitles in a file consist of, as the library hands them on. */
  private static final byte[] LINE =
      "Format: Start, End, ReadOrder, Layer, Style, Name, MarginL, MarginR, MarginV, Effect, Text".getBytes(StandardCharsets.UTF_8);

  /** Nobody misses this much of the end of a film. */
  private static final long SMALL_REST_US = 10_000_000;

  private final FfmpegProgressiveMediaExtractor ffmpeg;
  private final Input input;
  private final ReopeningDataSource file;
  /** FFmpeg does not get over an interrupted read, and would take the end of the file for an error later. */
  private boolean isBroken;
  /** Where FFmpeg believes to be in the file. The player opens it at the start after every jump. */
  private long place = -1;
  private boolean hasVideo;
  private long durationUs = C.TIME_UNSET;
  private long lastUs;

  private FfmpegOpener(Input input, ReopeningDataSource file) {
    this.input = input;
    this.file = file;
    ffmpeg = new FfmpegProgressiveMediaExtractor(file);
  }

  public static ProgressiveMediaSource.Factory sources(DataSource.Factory files) {
    // The player makes both right after each other on the same thread, and FFmpeg needs the one that belongs to it.
    ThreadLocal<FfmpegOpener> latest = new ThreadLocal<>();
    return new ProgressiveMediaSource.Factory(
        () -> {
          Input input = new Input(files.createDataSource());
          ReopeningDataSource file = new ReopeningDataSource(input);
          latest.set(new FfmpegOpener(input, file));
          return file;
        },
        id -> {
          FfmpegOpener opener = latest.get();
          latest.remove();
          if (opener == null) throw new IllegalStateException("There is no file to open");
          return opener;
        });
  }

  @Override
  public void init(@NonNull DataReader reader, @NonNull Uri uri, @NonNull Map<String, List<String>> headers, long position, long length, @NonNull ExtractorOutput output) throws IOException {
    told(() -> {
      if (isBroken) {
        ffmpeg.release();
        isBroken = false;
        place = -1;
      }
      if (place >= 0) file.seek(place);
      ffmpeg.init(reader, uri, headers, position, length, corrected(output));
      return 0;
    });
  }

  @Override
  public int read(@NonNull PositionHolder position) throws IOException {
    try {
      return told(() -> {
        int result = ffmpeg.read(position);
        // The clock would run on to the full length without a picture, and the film count as watched.
        if (result == C.RESULT_END_OF_INPUT && hasVideo && durationUs != C.TIME_UNSET && durationUs - lastUs > Math.max(SMALL_REST_US, durationUs / 20))
          throw ParserException.createForMalformedContainer("The file ends too early", null);
        return result;
      });
    } finally {
      place = file.getPosition();
    }
  }

  private interface Work { int run() throws IOException; }

  private int told(Work work) throws IOException {
    input.problem = null;
    try {
      return work.run();
    } catch (ParserException e) {
      isBroken = true;
      if (input.problem == null) throw e;
      throw ParserException.createForMalformedContainer("Lost the file", new InputLost(input.problem));
    } catch (RuntimeException e) {
      // Otherwise the player would take it for a lost connection.
      isBroken = true;
      throw ParserException.createForMalformedContainer("FFmpeg found something odd", e);
    }
  }

  /** Makes up for what FFmpeg tells in another way than the player's own extractors. */
  private ExtractorOutput corrected(ExtractorOutput output) {
    return new ForwardingExtractorOutput(new SubtitleTranscodingExtractorOutput(output, new Subtitles())) {
      @NonNull
      @Override
      public TrackOutput track(int id, int type) {
        if (type == C.TRACK_TYPE_VIDEO) hasVideo = true;
        return new Track(super.track(id, type));
      }

      @Override
      public void seekMap(@NonNull SeekMap seekMap) {
        durationUs = seekMap.getDurationUs();
        super.seekMap(seekMap);
      }
    };
  }

  private final class Track extends ForwardingTrackOutput {
    /** Of sound whose description is only in the sound itself, until the first of it is here. */
    private Format undescribed;
    private boolean hasHeaders;
    private int cut;

    Track(TrackOutput output) { super(output); }

    @Override
    public void format(@NonNull Format format) {
      if (MimeTypes.AUDIO_AAC.equals(format.sampleMimeType) && format.initializationData.isEmpty()) {
        undescribed = format;
        return;
      }
      boolean isStyled = MimeTypes.TEXT_SSA.equals(format.sampleMimeType) && format.initializationData.size() == 2;
      super.format(isStyled ? format.buildUpon().setInitializationData(Arrays.asList(LINE, format.initializationData.get(1))).build() : format);
    }

    @Override
    public void sampleData(ParsableByteArray data, int length) {
      byte[] bytes = data.getData();
      int start = data.getPosition();
      boolean isHeader = length > 7 && (bytes[start] & 0xFF) == 0xFF && (bytes[start + 1] & 0xF6) == 0xF0;
      if (undescribed != null) {
        hasHeaders = isHeader;
        // Not from the format: with HE-AAC FFmpeg tells twice the rate that the decoder has to know.
        super.format(!isHeader ? undescribed : undescribed.buildUpon().setInitializationData(Collections.singletonList(AacUtil.buildAudioSpecificConfig(
            ((bytes[start + 2] >> 6) & 3) + 1, (bytes[start + 2] >> 2) & 15, (bytes[start + 2] & 1) << 2 | ((bytes[start + 3] >> 6) & 3)))).build());
        undescribed = null;
      }
      cut = hasHeaders && isHeader ? ((bytes[start + 1] & 1) != 0 ? 7 : 9) : 0;
      data.skipBytes(cut);
      super.sampleData(data, length - cut);
    }

    @Override
    public void sampleMetadata(long timeUs, int flags, int size, int offset, CryptoData cryptoData) {
      lastUs = Math.max(lastUs, timeUs);
      super.sampleMetadata(timeUs, flags, size - cut, offset, cryptoData);
    }
  }

  /** DVD and DVB subtitles without their description, as on a DVD, would stop the whole film. */
  private static final class Subtitles implements SubtitleParser.Factory {
    private final SubtitleParser.Factory usual = new DefaultSubtitleParserFactory();

    @Override
    public boolean supportsFormat(@NonNull Format format) {
      boolean needsDescription = MimeTypes.APPLICATION_VOBSUB.equals(format.sampleMimeType) || MimeTypes.APPLICATION_DVBSUBS.equals(format.sampleMimeType);
      return !(needsDescription && format.initializationData.isEmpty()) && usual.supportsFormat(format);
    }

    @Override public int getCueReplacementBehavior(@NonNull Format format) { return usual.getCueReplacementBehavior(format); }
    @NonNull @Override public SubtitleParser create(@NonNull Format format) { return usual.create(format); }
  }

  @Override public void seek(long position, long timeUs) { ffmpeg.seek(position, timeUs); }
  @Override public long getCurrentInputPosition() { return ffmpeg.getCurrentInputPosition(); }
  @Override public void disableSeekingOnMp3Streams() { ffmpeg.disableSeekingOnMp3Streams(); }
  @Override public String getUnderlyingImplementationName() { return ffmpeg.getUnderlyingImplementationName(); }
  @Override public void release() { ffmpeg.release(); }

  /** Remembers what went wrong with the file itself. Behind its end there is simply nothing, as in one that is not complete yet. */
  private static final class Input implements DataSource {
    private final DataSource file;
    private boolean isBehindEnd;
    IOException problem;

    Input(DataSource file) { this.file = file; }

    private IOException noted(IOException e) { return problem = e; }

    @Override
    public long open(@NonNull DataSpec spec) throws IOException {
      isBehindEnd = false;
      try {
        return file.open(spec);
      } catch (IOException e) {
        isBehindEnd = spec.position > 0 && DataSourceException.isCausedByPositionOutOfRange(e);
        if (isBehindEnd) return 0;
        throw noted(e);
      }
    }

    @Override
    public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
      if (isBehindEnd) return C.RESULT_END_OF_INPUT;
      try { return file.read(buffer, offset, length); } catch (IOException e) { throw noted(e); }
    }

    @Override public void addTransferListener(@NonNull TransferListener listener) { file.addTransferListener(listener); }
    @Override public Uri getUri() { return file.getUri(); }
    @NonNull @Override public Map<String, List<String>> getResponseHeaders() { return file.getResponseHeaders(); }
    @Override public void close() throws IOException { file.close(); }
  }
}
