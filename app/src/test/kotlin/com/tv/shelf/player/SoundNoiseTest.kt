package com.tv.shelf.player

import com.tv.shelf.player.edit.Fourier
import com.tv.shelf.player.edit.HissFilter
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundNoiseTest {
  private val rate = 48_000
  private fun FloatArray.filtered() = HissFilter(rate).let { filter -> (this + FloatArray(filter.delay)).map(filter::next).drop(filter.delay).toFloatArray() }
  private fun loudness(sound: List<Float>) = 10 * log10(sound.sumOf { (it * it).toDouble() } / sound.size + 1e-12)
  private fun FloatArray.seconds(from: Double, to: Double) = slice((from * rate).toInt() until (to * rate).toInt())
  private fun hiss(seconds: Int, level: Float) = Random(1).let { r -> FloatArray(seconds * rate) { (r.nextGaussian() * level).toFloat() } }
  /** Syllables: a few pitches together, on and off. */
  private fun voice(seconds: Int) = FloatArray(seconds * rate) { i ->
    val t = i / rate.toDouble()
    val isOn = t % 0.7 < 0.45
    if (isOn) (listOf(220, 440, 660, 1100).sumOf { sin(2 * PI * it * t) } * 0.08 * sin(PI * (t % 0.7) / 0.45)).toFloat() else 0f
  }

  @Test fun transformsThereAndBack() {
    val r = Random(2)
    val real = FloatArray(1024) { r.nextFloat() - 0.5f }
    val (a, b) = real.copyOf() to FloatArray(1024)
    Fourier(1024).run {
      forward(a, b)
      backward(a, b)
    }
    real.indices.forEach { assertEquals(real[it], a[it], 1e-5f) }
    // One pitch ends up in one place.
    val (tone, nothing) = FloatArray(1024) { sin(2 * PI * 5 * it / 1024).toFloat() } to FloatArray(1024)
    Fourier(1024).forward(tone, nothing)
    assertEquals(512f, abs(nothing[5]), 1e-2f)
    assertEquals(0f, nothing[6], 1e-2f)
  }

  @Test fun leavesCleanSoundAlone() {
    val clean = voice(6)
    val out = clean.filtered()
    assertEquals(clean.size, out.size)
    // At the same moment, too: what differs is far quieter than the sound.
    val change = FloatArray(clean.size) { out[it] - clean[it] }
    println("clean voice: ${loudness(clean.seconds(1.0, 5.0))} dB, changed by ${loudness(change.seconds(1.0, 5.0))} dB")
    assertTrue("${loudness(change.seconds(1.0, 5.0))}", loudness(change.seconds(1.0, 5.0)) < loudness(clean.seconds(1.0, 5.0)) - 25)
    assertTrue(FloatArray(rate).filtered().all { it == 0f })
  }

  @Test fun takesHissAway() {
    val hiss = hiss(8, 0.01f)
    val quieter = loudness(hiss.seconds(4.0, 8.0)) - loudness(hiss.filtered().seconds(4.0, 8.0))
    println("hiss alone is $quieter dB quieter")
    assertTrue("$quieter", quieter > 12)
  }

  @Test fun isNotFooledBySilence() {
    val hiss = hiss(6, 0.01f)
    // Nothing at the start, as in most videos, and once more in the middle.
    for (i in 0 until rate) hiss[i] = 0f
    for (i in 3 * rate until 3 * rate + rate / 2) hiss[i] = 0f
    val out = hiss.filtered()
    listOf(2.0 to 3.0, 4.0 to 6.0).forEach { (from, to) ->
      val quieter = loudness(hiss.seconds(from, to)) - loudness(out.seconds(from, to))
      println("hiss after a gap is $quieter dB quieter")
      assertTrue("$quieter", quieter > 9)
    }
  }

  @Test fun keepsTheVoiceInIt() {
    val voice = voice(10)
    val hiss = hiss(10, 0.012f)
    val out = FloatArray(voice.size) { voice[it] + hiss[it] }.filtered()
    fun wrong(sound: FloatArray) = loudness(FloatArray(voice.size) { sound[it] - voice[it] }.seconds(4.0, 10.0))
    val before = loudness(hiss.seconds(4.0, 10.0))
    println("noise in the voice: $before dB before, ${wrong(out)} dB after")
    assertTrue("${wrong(out)}", wrong(out) < before - 6)
    // And it is as loud as before.
    assertEquals(loudness(voice.seconds(4.0, 10.0)), loudness(out.seconds(4.0, 10.0)), 1.0)
  }

  @Test fun keepsAHeldNote() {
    val note = FloatArray(10 * rate) { (0.1 * sin(2 * PI * 523 * it / rate)).toFloat() }
    val hiss = hiss(10, 0.003f)
    val out = FloatArray(note.size) { note[it] + hiss[it] }.filtered()
    assertEquals(loudness(note.seconds(6.0, 9.0)), loudness(out.seconds(6.0, 9.0)), 1.0)
  }
}
