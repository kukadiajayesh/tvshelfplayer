package com.tv.shelf.player

import com.tv.shelf.player.player.mix
import org.junit.Assert.assertEquals
import org.junit.Test

class MixTest {
  @Test fun findsTheColorInTheMiddle() {
    assertEquals(0xFF7F7F7F.toInt(), mix(0xFFFFFFFF.toInt(), 0xFF000000.toInt()))
    // No channel spills over into the next one.
    assertEquals(0xFF7F0040.toInt(), mix(0xFFFF0100.toInt(), 0xFF000080.toInt()))
    assertEquals(0xFF204060.toInt(), mix(0xFF204060.toInt(), 0xFF204060.toInt()))
  }
}
