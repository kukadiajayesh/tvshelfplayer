package com.tv.shelf.player.edit

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Takes hiss, hum and the noise of fans and wind out of one channel. It looks at the sound in short pieces, finds out for
 * each pitch what is there even in the quietest moments of the last seconds, and holds back whatever is hardly louder.
 * The sound comes out as long as it went in, only [delay] samples later.
 */
class HissFilter(sampleRate: Int) {
  // Long enough to tell pitches apart, short enough that nothing is heard before it happens.
  private val size = if (sampleRate > 24_000) 2048 else 1024
  private val hop = size / 4
  private val bins = size / 2 + 1
  val delay = size

  /** Rises and falls smoothly. Used once before and once after, and the pieces overlap so that they add up to one again. */
  private val window = FloatArray(size) { sqrt(0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
  private val fourier = Fourier(size)
  private val past = FloatArray(size)
  private val sum = FloatArray(size)
  private val real = FloatArray(size)
  private val imaginary = FloatArray(size)

  private val power = FloatArray(bins)
  /** The quietest of the last few stretches of time, and of the one going on now. */
  private val quietest = Array(STRETCHES) { FloatArray(bins) { Float.MAX_VALUE } }
  private val stretch = (STRETCH_SECONDS * sampleRate / hop).toInt().coerceAtLeast(1)
  private var pieces = 0
  private val noise = FloatArray(bins)
  private val floor = FloatArray(bins)
  private val gain = FloatArray(bins) { 1f }
  private val before = FloatArray(bins)

  private var filled = 0
  private val ready = FloatArray(hop)

  /** Hands [sample] in and takes the one from [delay] samples ago out. */
  fun next(sample: Float): Float {
    val out = ready[filled]
    past[size - hop + filled] = sample
    if (++filled == hop) {
      filled = 0
      filter()
    }
    return out
  }

  private fun filter() {
    for (i in 0 until size) {
      real[i] = past[i] * window[i]
      imaginary[i] = 0f
    }
    fourier.forward(real, imaginary)
    findNoise()
    for (k in 0 until bins) {
      val loud = real[k] * real[k] + imaginary[k] * imaginary[k]
      val level = noise[k]
      val target = if (level <= 0f) 1f else {
        // How much louder than the noise it is, mostly judged by the piece before. Without that, single pitches would twitter.
        val now = (loud / level - 1).coerceAtLeast(0f)
        val ratio = STEADY * before[k] + (1 - STEADY) * now
        (ratio / (1 + ratio)).coerceAtLeast(LEAST)
      }
      gain[k] = target
      before[k] = if (level <= 0f) 0f else target * target * loud / level
      real[k] *= target
      imaginary[k] *= target
      // The other half mirrors this one.
      if (k in 1 until size / 2) {
        real[size - k] = real[k]
        imaginary[size - k] = -imaginary[k]
      }
    }
    fourier.backward(real, imaginary)
    for (i in 0 until size) sum[i] += real[i] * window[i] / 2
    sum.copyInto(ready, 0, 0, hop)
    sum.copyInto(sum, 0, hop, size)
    sum.fill(0f, size - hop, size)
    past.copyInto(past, 0, hop, size)
  }

  /** How loud the noise is, as the average of its squared samples. */
  private var level = Float.MAX_VALUE
  /** Whether the sound has faded into the silence that is there now. */
  private var hasFaded = false

  private fun loudness(from: Int): Float {
    var loud = 0f
    for (i in from until from + hop) loud += past[i] * past[i]
    return loud / hop
  }

  /**
   * Whether part of the last piece is missing, as at the start of many videos and between two scenes: there is nothing at
   * all, and right before that there was as much noise as ever. That is no noise that is especially quiet. Taken for one, it
   * would let all noise through for the next seconds. But where the sound fades into nothing, there really is no noise.
   */
  private fun hasGap(): Boolean {
    if (loudness(size - hop) < NOTHING) {
      val before = loudness(size - 2 * hop)
      if (before >= NOTHING) hasFaded = level != Float.MAX_VALUE && before < level / 4
    }
    return !hasFaded && (0 until size step hop).any { loudness(it) < NOTHING }
  }

  private fun findNoise() {
    if (hasGap()) return
    val now = quietest[pieces / stretch % STRETCHES]
    if (pieces % stretch == 0) now.fill(Float.MAX_VALUE)
    for (k in 0 until bins) {
      val loud = real[k] * real[k] + imaginary[k] * imaginary[k]
      power[k] = if (pieces == 0) loud else 0.85f * power[k] + 0.15f * loud
      if (power[k] < now[k]) now[k] = power[k]
      var least = Float.MAX_VALUE
      for (one in quietest) if (one[k] < least) least = one[k]
      // The quietest moment is quieter than the noise is on average.
      floor[k] = least * BIAS
    }
    pieces++
    level = floor.sum() / BIAS * 4 / size / size
    // A held note is there all the time as well, but it stands out from the pitches around it. Noise does not.
    var total = 0f
    for (k in 0 until minOf(NEIGHBOURS, bins)) total += floor[k]
    for (k in 0 until bins) {
      if (k + NEIGHBOURS < bins) total += floor[k + NEIGHBOURS]
      if (k - NEIGHBOURS - 1 >= 0) total -= floor[k - NEIGHBOURS - 1]
      val count = minOf(k + NEIGHBOURS, bins - 1) - maxOf(k - NEIGHBOURS, 0) + 1
      var around = 0f
      // Without the pitch itself and those next to it, into which it spills.
      for (j in maxOf(k - 3, 0)..minOf(k + 3, bins - 1)) around += floor[j]
      val own = minOf(k + 3, bins - 1) - maxOf(k - 3, 0) + 1
      noise[k] = minOf(floor[k], 3f * ((total - around).coerceAtLeast(0f) / (count - own).coerceAtLeast(1)))
    }
  }

  private companion object {
    /** Six stretches of half a second: nobody talks for three seconds without a breath. */
    const val STRETCHES = 6
    const val STRETCH_SECONDS = 0.5f
    const val STEADY = 0.96f
    const val BIAS = 1.7f
    /** Some of it stays, 20 dB more quiet. Silence with holes in it sounds worse than a little noise. */
    const val LEAST = 0.1f
    const val NEIGHBOURS = 24
    /** More quiet than the last digit of the sound on a CD. */
    const val NOTHING = 1e-10f
  }
}

/** The fast Fourier transform for [size] numbers, which has to be a power of two. */
internal class Fourier(private val size: Int) {
  private val cosines = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
  private val sines = FloatArray(size / 2) { sin(2 * PI * it / size).toFloat() }
  private val bits = Integer.numberOfTrailingZeros(size)
  init { require(size == 1 shl bits) }

  fun forward(real: FloatArray, imaginary: FloatArray) {
    for (i in 0 until size) {
      val j = Integer.reverse(i) ushr (32 - bits)
      if (j > i) {
        real[i] = real[j].also { real[j] = real[i] }
        imaginary[i] = imaginary[j].also { imaginary[j] = imaginary[i] }
      }
    }
    var half = 1
    while (half < size) {
      val step = size / (2 * half)
      for (start in 0 until size step 2 * half) for (k in 0 until half) {
        val c = cosines[k * step]
        val s = -sines[k * step]
        val a = start + k
        val b = a + half
        val r = real[b] * c - imaginary[b] * s
        val i = real[b] * s + imaginary[b] * c
        real[b] = real[a] - r
        imaginary[b] = imaginary[a] - i
        real[a] += r
        imaginary[a] += i
      }
      half *= 2
    }
  }

  fun backward(real: FloatArray, imaginary: FloatArray) {
    // The same with the two parts swapped.
    forward(imaginary, real)
    for (i in 0 until size) {
      real[i] /= size
      imaginary[i] /= size
    }
  }
}

/** Puts a [HissFilter] on every channel of the sound of a video. */
@OptIn(UnstableApi::class)
class SoundNoise : BaseAudioProcessor() {
  private var filters = emptyList<HissFilter>()
  /** How much of what comes out first is only the delay. */
  private var toSkip = 0

  override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
    if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) throw UnhandledAudioFormatException(inputAudioFormat)
    return inputAudioFormat
  }

  @Suppress("OVERRIDE_DEPRECATION")
  override fun onFlush() {
    filters = List(inputAudioFormat.channelCount.coerceAtLeast(0)) { HissFilter(inputAudioFormat.sampleRate) }
    toSkip = filters.firstOrNull()?.delay ?: 0
  }

  override fun queueInput(inputBuffer: ByteBuffer) {
    if (!inputBuffer.hasRemaining()) return
    val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
    val frames = inputBuffer.remaining() / inputAudioFormat.bytesPerFrame
    val output = replaceOutputBuffer(frames * inputAudioFormat.bytesPerFrame)
    repeat(frames) { frame(output, isFloat) { if (isFloat) inputBuffer.float else inputBuffer.short / 32768f } }
    output.flip()
  }

  override fun onQueueEndOfStream() {
    if (filters.isEmpty()) return
    // What is still in the filters.
    val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
    val output = replaceOutputBuffer(filters[0].delay * inputAudioFormat.bytesPerFrame)
    repeat(filters[0].delay) { frame(output, isFloat) { 0f } }
    output.flip()
  }

  private inline fun frame(output: ByteBuffer, isFloat: Boolean, sample: () -> Float) {
    val isSkipped = toSkip > 0
    if (isSkipped) toSkip--
    for (filter in filters) {
      val out = filter.next(sample())
      if (!isSkipped) if (isFloat) output.putFloat(out) else output.putShort((out * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
    }
  }

  override fun onReset() { filters = emptyList() }
}
