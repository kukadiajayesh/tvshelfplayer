# Hardware and software video decoding on Android

This guide describes a three-mode design for an Android video player: how each
mode works, how the player chooses one, and what it does when one fails.

## 1. The basics

A video file has two layers:

- **Container** (MKV, MP4, AVI, TS): holds the video, audio and subtitle streams.
- **Codec** (H.264, H.265, VP9, AV1): how each stream is compressed.

Playing a file takes four steps:

```text
file → demux (split the container) → decode (decompress) → sync → display
```

The decode step can run in two places:

| | Hardware decoding | Software decoding |
|---|---|---|
| Runs on | A dedicated video block in the chip | The CPU |
| Power use | Low | High |
| Formats | Only what the chip supports | Almost anything the library supports |
| 4K playback | Usually smooth | Depends on the CPU and codec |
| Behaviour | Varies between devices | The same on every device |

## 2. Three playback modes

| Mode | Demuxer | Video decoder | Control |
|---|---|---|---|
| **Platform player** | Android | Android's choice | Least |
| **Direct hardware** | FFmpeg | `MediaCodec` | High |
| **Software** | FFmpeg | FFmpeg | Full |

### Platform player

The app gives a file and a `Surface` to `MediaPlayer`, and Android does the rest.
It is simple, but limited to containers and audio formats that Android supports.

A second, FFmpeg-based player can run beside it to supply embedded subtitles or
audio that Android can't handle. The two clocks must then be kept in sync.

### Direct hardware

FFmpeg opens the container and the app passes the compressed packets to
`MediaCodec`. This combines FFmpeg's wide container support with the chip's
decoder. The app controls sync, subtitles, audio and speed itself.

### Software

FFmpeg demuxes and decodes. This is the most compatible mode and the most
demanding, because the CPU handles every pixel.

## 3. Finding out what the device supports

At startup, go through `MediaCodecList` and, for each decoder, record:

1. **The codec**, from its MIME type, such as `video/avc` or `video/hevc`.
2. **Whether it is hardware.** Use `isHardwareAccelerated()` on Android 10
   (API 29) and later. Older versions need a guess based on the component name:
   for example, `OMX.google.*` is software.
3. **The supported profiles.** This matters most for 10-bit video.

`MediaCodec` does not always mean hardware. Android also ships software decoders
behind the same API, so check.

### The 10-bit trap

A chip may support H.264 but not 10-bit H.264. Both use the MIME type
`video/avc`, so checking the MIME type alone isn't enough. An unsupported profile
may fail, show corrupted video or hang the decoder.

Treat these as separate entries, and mark them unsafe unless the profile is listed:

| Format | Profile to look for |
|---|---|
| H.264 10-bit | `AVCProfileHigh10` |
| H.265 10-bit | `HEVCProfileMain10`, `HEVCProfileMain10HDR10` |

Some devices also report support incorrectly, so real players keep a short list
of exceptions for specific models.

## 4. Choosing a mode

Check in this order; a later rule overrides an earlier one:

1. The app default: a hardware mode.
2. The user's setting, which can differ for local files and network streams.
3. A setting for that file extension.

Storing the modes as bit flags makes it easy to track which are still available:

```kotlin
const val PLATFORM = 1
const val SOFTWARE = 2
const val DIRECT_HW = 4

var available = PLATFORM or SOFTWARE or DIRECT_HW
```

## 5. Falling back when a mode fails

| Failed mode | Try next | Otherwise |
|---|---|---|
| Platform player | Direct hardware | Software, if the codec is unsafe or direct hardware is off |
| Direct hardware | Platform player | Software, if the codec is unsafe or unsupported |
| Software | The preferred hardware mode | Report an error |

Two rules keep this reliable:

- **Remove a failed mode** from the available set. Each mode is tried at most
  once, so the player can't loop forever.
- **Don't automatically try hardware for an unsafe codec.** A hang is worse than
  slow playback.

```kotlin
available = available and failed.inv()   // never retry the failed mode
```

Save the playback position before switching, then seek back to it.

## 6. Inside the direct hardware mode

```text
FFmpeg packet → input buffer → chip decodes → output buffer → Surface
```

1. **Create** a decoder for the MIME type.
2. **Configure** it with the width, height, codec setup data and a `Surface`.
3. **Feed** compressed packets into input buffers.
4. **Drain** output buffers and release each one to the screen at the right time.
5. **Flush** when seeking, so old frames are discarded.

### Codec setup data

The decoder needs headers before the first frame. They are passed as `csd-0`,
`csd-1` and so on:

| Codec | Setup data |
|---|---|
| H.264 | `csd-0` = SPS, `csd-1` = PPS |
| H.265 | `csd-0` = VPS + SPS + PPS |
| AAC | `csd-0` = AudioSpecificConfig |

### Converting H.264 and H.265 packets

MP4 and MKV put a **length** before each unit of data. `MediaCodec` expects a
**start code** (`00 00 00 01`), known as Annex B format. The player must convert
every packet, or the decoder will fail or show nothing.

### Showing frames at the right time

- `releaseOutputBuffer(index, true)` shows the frame as soon as possible.
- `releaseOutputBuffer(index, timeNs)` shows it at an exact time, which gives
  smoother motion.
- `releaseOutputBuffer(index, false)` drops it, which is useful when running late.

### Minimal example

This uses Android's `MediaExtractor` in place of FFmpeg. `MediaExtractor` supplies
the setup data and the correct packet format, so no conversion is needed.

```kotlin
// Run on a background thread. Real code also needs error handling and a stop flag.
fun playVideo(path: String, surface: Surface) {
    val extractor = MediaExtractor().apply { setDataSource(path) }
    val track = (0 until extractor.trackCount).first {
        extractor.getTrackFormat(it)
            .getString(MediaFormat.KEY_MIME)!!.startsWith("video/")
    }
    extractor.selectTrack(track)

    val format = extractor.getTrackFormat(track)
    val codec = MediaCodec.createDecoderByType(
        format.getString(MediaFormat.KEY_MIME)!!
    )
    codec.configure(format, surface, null, 0)
    codec.start()

    val info = MediaCodec.BufferInfo()
    var inputDone = false
    var outputDone = false
    var startNs = -1L

    while (!outputDone) {
        // Feed compressed data
        if (!inputDone) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
                val size = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                if (size < 0) {
                    codec.queueInputBuffer(
                        i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                    )
                    inputDone = true
                } else {
                    codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
        }

        // Show decoded frames
        val o = codec.dequeueOutputBuffer(info, 10_000)
        if (o >= 0) {
            val ptsNs = info.presentationTimeUs * 1000
            if (startNs < 0) startNs = System.nanoTime() - ptsNs
            val showAt = startNs + ptsNs

            // Don't release frames too far ahead of time
            val waitMs = (showAt - System.nanoTime()) / 1_000_000 - 20
            if (waitMs > 0) Thread.sleep(waitMs)

            if (info.size > 0) codec.releaseOutputBuffer(o, showAt)
            else codec.releaseOutputBuffer(o, false)

            outputDone =
                info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        }
    }

    codec.stop()
    codec.release()
    extractor.release()
}
```

## 7. Inside the software mode

```text
packet → avcodec_send_packet → avcodec_receive_frame → YUV frame → RGB → screen
```

One packet doesn't always produce one frame. Frames can be stored in a different
order from the one they are shown in, so the decoder may hold some back. Send a
packet, then keep receiving until it asks for more input:

```c
// At the end of the file, send NULL to get the remaining frames.
avcodec_send_packet(ctx, packet);
while (avcodec_receive_frame(ctx, frame) == 0) {
    show_frame(frame);        // your own sync and drawing code
    av_frame_unref(frame);
}
```

### Getting pixels on screen

Decoders produce **YUV** (brightness plus colour), while screens use **RGB**.
There are two ways to convert:

- **On the CPU:** convert the frame, lock the `ANativeWindow`, copy the pixels in
  and post it. This is simple but slow at high resolutions.
- **On the GPU:** upload the Y, U and V planes as textures and convert them in an
  OpenGL shader. This is usually faster.

The direct hardware mode avoids this copying, because the chip can send its output
straight to the `Surface`. That is a large part of its advantage.

### Making it faster

| Technique | Effect | Cost |
|---|---|---|
| More decoding threads | Uses more CPU cores | More heat and memory |
| NEON (ARM SIMD) code | Processes many pixels at once | None for the user |
| Skipping the loop filter | Less work per frame | Blockier picture |
| Dropping late frames | Keeps video in sync with audio | Less smooth motion |
| A faster library, such as `dav1d` for AV1 | Much faster decoding | A larger app |

## 8. Audio is a separate decision

Audio and video don't need the same mode. A player can decode video in hardware
and audio in software. Audio has three options:

1. **Software decoding** with FFmpeg. Audio is light work, so this is cheap.
2. **`MediaCodec`**, where the device supports the format.
3. **Passthrough**, which sends the compressed audio to a TV or receiver.

AC3 and DTS may need a licence to ship in an app, so check this before including
them.

Video usually follows the audio clock, because people notice audio glitches more
than a slightly late frame.

## 9. Which mode to use

| Situation | Best mode |
|---|---|
| H.264 or H.265 video on a modern device | Direct hardware |
| 4K or HDR | Direct hardware |
| A simple MP4 and a simple app | Platform player |
| 10-bit H.264 | Software on most devices |
| Old or rare codecs | Software |
| Corrupted picture in a hardware mode | Software |

## 10. Exercises

1. List every decoder on your device and mark which are hardware.
2. Get the example above playing an MP4 on a `SurfaceView`.
3. Add seeking, and see what happens if you forget to call `flush()`.
4. Add audio, and sync the video to the audio clock.
5. Decode the same file with FFmpeg, then compare CPU use and dropped frames.

## Further reading

- Android's `MediaCodec`, `MediaCodecList` and `MediaExtractor` documentation
- Media3 ExoPlayer: open-source playback built on `MediaCodec`
- FFmpeg's `decode_video.c` example
- VLC for Android and mpv: open-source players with both kinds of decoding
