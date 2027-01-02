package com.tv.shelf.player

import com.tv.shelf.player.player.DecodersInUse
import com.tv.shelf.player.player.Decoding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecodersInUseTest {
  @Test fun saysWhatAutomaticCameTo() {
    val inUse = DecodersInUse()
    assertEquals("Auto", inUse.short(Decoding.Automatic))
    inUse.picture = "c2.android.hevc.decoder"
    // Not every device says what kind it is.
    assertEquals("Auto", inUse.short(Decoding.Automatic))
    inUse.pictureKind = Decoding.Software
    assertEquals("Auto: SW", inUse.short(Decoding.Automatic))
    assertEquals("SW", inUse.short(Decoding.Software))
  }

  @Test fun tellsPictureAndSoundApart() {
    val inUse = DecodersInUse().apply { picture = "OMX.amlogic.hevc.decoder"; pictureKind = Decoding.Hardware; isSoundPassedOn = true }
    assertEquals("Picture: hardware, OMX.amlogic.hevc.decoder\nSound: by the TV or receiver", inUse.details)
    inUse.isSoundPassedOn = false
    inUse.sound = "ffmpeg6.0-eac3"
    assertEquals("Sound: by the app, FFmpeg", inUse.details.lines().last())
    inUse.sound = "c2.android.aac.decoder"
    assertEquals("Sound: by the device, c2.android.aac.decoder", inUse.details.lines().last())
  }

  @Test fun saysWhenTheAppDecodesThePicture() {
    val inUse = DecodersInUse().apply { picture = "ffmpegn8.0-h264"; pictureKind = Decoding.Software; sound = "ffmpegn8.0-dca" }
    assertTrue(inUse.isPictureByApp)
    assertEquals("Auto: SW", inUse.short(Decoding.Automatic))
    assertEquals("Picture: by the app, FFmpeg\nSound: by the app, FFmpeg", inUse.details)
    inUse.picture = "OMX.amlogic.hevc.decoder"
    assertFalse(inUse.isPictureByApp)
  }

  @Test fun saysWhenTheAppOpensTheFile() {
    val inUse = DecodersInUse().apply { picture = "OMX.amlogic.avc.decoder"; pictureKind = Decoding.Hardware; isOpenedByApp = true }
    assertEquals("HW+", inUse.short(Decoding.HardwarePlus))
    assertEquals("Auto: HW+", inUse.short(Decoding.Automatic))
    assertTrue(inUse.details.startsWith("File: opened by the app, FFmpeg\nPicture: hardware, OMX.amlogic.avc.decoder\n"))
    inUse.isOpenedByApp = false
    assertEquals("HW", inUse.short(Decoding.Hardware))
    // The app decodes as well, so that is all there is to say.
    inUse.apply { picture = "ffmpegn8.0-h264"; pictureKind = Decoding.Software; isOpenedByApp = true }
    assertEquals("SW", inUse.short(Decoding.Software))
  }
}
