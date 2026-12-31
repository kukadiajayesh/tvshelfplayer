package com.tv.shelf.player

import com.tv.shelf.player.edit.Coding
import com.tv.shelf.player.edit.Edit
import com.tv.shelf.player.edit.Facts
import com.tv.shelf.player.edit.PcOutput
import com.tv.shelf.player.edit.PictureSize
import com.tv.shelf.player.edit.bitrateFor
import com.tv.shelf.player.edit.equalParts
import com.tv.shelf.player.edit.parseTime
import com.tv.shelf.player.edit.partsAt
import com.tv.shelf.player.edit.pieceOf
import com.tv.shelf.player.files.Target
import java.nio.ByteBuffer
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanTest {
  @Test fun readsTimes() {
    assertEquals(3_900_000L, parseTime("1:05:00"))
    assertEquals(750_000L, parseTime(" 12:30 "))
    assertEquals(90_000L, parseTime("90"))
    assertEquals(5_400_000L, parseTime("90:00"))
    listOf("", "a", "1:5", "1:60", "1:2:3:4", "-1", "1:", ":30", "1.5").forEach { assertNull(it, parseTime(it)) }
  }

  @Test fun splits() {
    assertEquals(listOf(0L..3333L, 3333L..6666L, 6666L..10_000L), equalParts(10_000, 3))
    assertEquals(listOf(0L..60_000L, 60_000L..120_000L, 120_000L..200_000L), partsAt("2:00, 1:00, 60", 200_000))
    listOf("", "x", "0", "3:20", "1:00, 9:00").forEach { assertThrows(it, IllegalArgumentException::class.java) { partsAt(it, 200_000) } }
    assertEquals(0L..60_000L, pieceOf("", "1:00", 200_000))
    assertEquals(60_000L..200_000L, pieceOf("1:00", "9:00", 200_000))
    listOf("" to "", "2:00" to "1:00", "1:00" to "1:00", "x" to "").forEach { (from, to) -> assertThrows(IllegalArgumentException::class.java) { pieceOf(from, to, 200_000) } }
  }

  @Test fun onlyMakesANewPictureIfItHasTo() {
    val facts = Facts(1000, "video/avc", 1920, 1080, 24f, "audio/mp4a-latm", 2, false, 5_000_000)
    assertFalse(facts.needsNewPicture(Edit.Convert(Coding.H264, PictureSize.Same)))
    // It never gets larger.
    assertFalse(facts.needsNewPicture(Edit.Convert(Coding.H264, PictureSize.P1080)))
    assertTrue(facts.needsNewPicture(Edit.Convert(Coding.H264, PictureSize.P720)))
    assertTrue(facts.needsNewPicture(Edit.Convert(Coding.H265, PictureSize.Same)))
  }

  @Test fun choosesABitrate() {
    fun rate(coding: Coding, width: Int, height: Int, old: Long = 0, from: String = "video/avc", frames: Float = 24f) = bitrateFor(coding, width, height, Facts(1000, from, width, height, frames, null, 0, false, old))
    assertEquals(6_469_632, rate(Coding.H264, 1920, 1080))
    assertTrue(rate(Coding.H265, 1920, 1080) in 4_000_000..4_500_000)
    assertTrue(rate(Coding.H264, 1280, 720) in 3_300_000..3_700_000)
    // Hardly more than there was, but H.264 needs more for the same picture than H.265 did.
    assertEquals(2_500_000, rate(Coding.H264, 1920, 1080, old = 2_000_000))
    assertEquals(3_750_000, rate(Coding.H264, 1920, 1080, old = 2_000_000, from = "video/hevc"))
    assertEquals(400_000, rate(Coding.H264, 160, 90))
    // Some files do not say how many pictures there are in a second.
    assertEquals(rate(Coding.H264, 1280, 720, frames = 25f), rate(Coding.H264, 1280, 720, frames = -1f))
  }

  @Test fun writesInAnyOrder() {
    val file = ByteArray(4_000_000)
    var end = 0
    var trips = 0
    val output = PcOutput(object : Target {
      override fun write(bytes: ByteArray, count: Int, at: Long) { bytes.copyInto(file, at.toInt(), 0, count); end = maxOf(end, at.toInt() + count); trips++ }
      override fun cutAt(size: Long) { file.fill(0, size.toInt()); end = size.toInt() }
      override fun close() {}
    })
    val expected = ByteArray(4_000_000)
    val random = Random(1)
    var size = 0
    repeat(3000) {
      val piece = ByteArray(random.nextInt(1000)).also(random::nextBytes)
      if (it % 500 == 499) output.setPosition(random.nextInt(size).toLong())
      val at = output.position.toInt()
      assertEquals(piece.size, output.write(ByteBuffer.wrap(piece)))
      piece.copyInto(expected, at)
      size = maxOf(size, at + piece.size)
      assertEquals(size.toLong(), output.size)
      if (it % 500 == 499) output.setPosition(output.size)
    }
    output.close()
    assertEquals(size, end)
    assertArrayEquals(expected, file)
    assertTrue("$trips", trips < 25)
  }
}
