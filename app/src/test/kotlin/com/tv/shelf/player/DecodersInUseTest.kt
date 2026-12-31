package com.tv.shelf.player

import com.tv.shelf.player.player.DecodersInUse
import com.tv.shelf.player.player.Decoding
import org.junit.Assert.assertEquals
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
}
