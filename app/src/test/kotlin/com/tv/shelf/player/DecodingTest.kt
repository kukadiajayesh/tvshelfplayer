package com.tv.shelf.player

import com.tv.shelf.player.player.ChosenRenderers
import com.tv.shelf.player.player.Decoding
import com.tv.shelf.player.player.Ordinal
import com.tv.shelf.player.player.PassedSounds
import com.tv.shelf.player.player.PictureWatch
import org.junit.Assert.assertEquals
import org.junit.Test

class DecodingTest {
  @Test fun usesOnlyTheChosenKind() {
    fun allowed(isHardware: Boolean, isSoftware: Boolean) = Decoding.entries.filter { it.allows(isHardware, isSoftware) }
    assertEquals(listOf(Decoding.Automatic, Decoding.HardwarePlus, Decoding.Hardware), allowed(isHardware = true, isSoftware = false))
    assertEquals(listOf(Decoding.Automatic, Decoding.Software), allowed(isHardware = false, isSoftware = true))
    // Some devices do not say what a decoder is.
    assertEquals(listOf(Decoding.Automatic), allowed(isHardware = false, isSoftware = false))
  }

  @Test fun leavesToFfmpegOnlyWhatTheDeviceCannotDo() {
    fun uses(canDevice: Boolean, hasDeviceFailed: Boolean) = Decoding.entries.filter { it.usesFfmpeg(canDevice, hasDeviceFailed) }
    assertEquals(listOf(Decoding.Software), uses(canDevice = true, hasDeviceFailed = false))
    // H.264 with 10 bits, on most devices.
    assertEquals(listOf(Decoding.Automatic, Decoding.Software), uses(canDevice = false, hasDeviceFailed = false))
    assertEquals(listOf(Decoding.Automatic, Decoding.Software), uses(canDevice = true, hasDeviceFailed = true))
  }

  @Test fun givesUpADecoderThatShowsNothing() {
    val watch = PictureWatch()
    fun seconds(count: Int, shouldShow: Boolean = true) = (1..count).count { watch.tick(shouldShow) }
    assertEquals(0, seconds(PictureWatch.DARK_AFTER - 1))
    // Waiting for the network is not the decoder's fault.
    assertEquals(0, seconds(20, shouldShow = false))
    assertEquals(1, seconds(1))
    // The next one gets as much time.
    assertEquals(0, seconds(PictureWatch.DARK_AFTER - 1))
    watch.reset()
    assertEquals(0, seconds(PictureWatch.DARK_AFTER - 1))
    assertEquals(1, seconds(1))
  }

  @Test fun findsTheSameTrackInAFileThatWasTakenApartAnew() {
    // Two in English, told apart only by names that are gone now.
    val commentary = Ordinal(1, 3, "en")
    assertEquals(1, commentary.among(listOf("en", "en", "hi")))
    // FFmpeg left one out, or has them in another order.
    assertEquals(null, commentary.among(listOf("en", "hi")))
    assertEquals(null, commentary.among(listOf("en", "hi", "en")))
  }

  @Test fun knowsSoundsThatStandInForEachOther() {
    assertEquals(true, ChosenRenderers.isSameSound("audio/vnd.dts.hd", "audio/vnd.dts"))
    assertEquals(true, ChosenRenderers.isSameSound("audio/eac3-joc", "audio/eac3"))
    assertEquals(true, ChosenRenderers.isSameSound("audio/true-hd", "audio/true-hd"))
    assertEquals(false, ChosenRenderers.isSameSound("audio/vnd.dts.hd", "audio/ac3"))
    assertEquals(false, ChosenRenderers.isSameSound("audio/eac3", "audio/ac3"))
  }

  @Test fun givesUpPassingASoundOnOnlyIfItNeverWorks() {
    val sounds = PassedSounds()
    sounds.failed("audio/eac3-joc")
    assertEquals(emptySet<String>(), sounds.hopeless)
    sounds.worked("audio/eac3-joc")
    sounds.failed("audio/eac3-joc")
    sounds.failed("audio/vnd.dts.hd")
    sounds.failed("audio/vnd.dts.hd")
    assertEquals(setOf("audio/vnd.dts.hd"), sounds.hopeless)
  }

  @Test fun goesOnToTheNextOneWithEachPress() {
    val order = generateSequence(Decoding.Automatic) { it.next(it) }.take(5).toList()
    assertEquals(listOf(Decoding.Automatic, Decoding.HardwarePlus, Decoding.Hardware, Decoding.Software, Decoding.Automatic), order)
    // The one asked for did not work, and the app is back at automatic.
    assertEquals(Decoding.Hardware, Decoding.Automatic.next(asked = Decoding.HardwarePlus))
    assertEquals(Decoding.Software, Decoding.Automatic.next(asked = Decoding.Hardware))
    assertEquals(Decoding.HardwarePlus, Decoding.Automatic.next(asked = Decoding.Software))
  }
}
