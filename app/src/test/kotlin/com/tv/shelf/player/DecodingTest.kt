package com.tv.shelf.player

import com.tv.shelf.player.player.Decoding
import org.junit.Assert.assertEquals
import org.junit.Test

class DecodingTest {
  @Test fun usesOnlyTheChosenKind() {
    fun allowed(isHardware: Boolean, isSoftware: Boolean) = Decoding.entries.filter { it.allows(isHardware, isSoftware) }
    assertEquals(listOf(Decoding.Automatic, Decoding.Hardware), allowed(isHardware = true, isSoftware = false))
    assertEquals(listOf(Decoding.Automatic, Decoding.Software), allowed(isHardware = false, isSoftware = true))
    // Some devices do not say what a decoder is.
    assertEquals(listOf(Decoding.Automatic), allowed(isHardware = false, isSoftware = false))
  }
}
