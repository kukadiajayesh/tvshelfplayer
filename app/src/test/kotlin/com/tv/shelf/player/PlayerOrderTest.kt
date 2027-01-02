package com.tv.shelf.player

import com.tv.shelf.player.player.OtherPlayer
import com.tv.shelf.player.player.OtherPlayers
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerOrderTest {
  private val mx = OtherPlayer("mx", "", "MX Player")
  private val vlc = OtherPlayer("vlc", "", "VLC")

  @Test fun putsThePlayerPickedMostFirst() {
    fun order(vararg picks: Pair<String, Int>) = OtherPlayers.inOrder(listOf(mx, vlc), usual = null, picks.toMap())
    assertEquals(listOf(null, mx, vlc), order())
    assertEquals(listOf(vlc, null, mx), order("vlc" to 1))
    assertEquals(listOf(vlc, mx, null), order("vlc" to 5, "mx" to 2, "built-in" to 1))
    // Until there is something to go by, it is the one from the settings.
    assertEquals(listOf(vlc, null, mx), OtherPlayers.inOrder(listOf(mx, vlc), usual = vlc, emptyMap()))
    assertEquals(listOf(mx, vlc, null), OtherPlayers.inOrder(listOf(mx, vlc), usual = vlc, mapOf("mx" to 1)))
    // Three at most are often, and somebody has to be left for the others.
    fun often(vararg picks: Pair<String, Int>) = OtherPlayers.often(order(*picks), picks.toMap())
    assertEquals(listOf(0, 1, 2, 0), listOf(often(), often("vlc" to 1), often("vlc" to 5, "mx" to 2), often("vlc" to 5, "mx" to 2, "built-in" to 1)))
    // One that was removed since does not matter.
    assertEquals(listOf(null, mx, vlc), order("gone" to 9, "built-in" to 2, "mx" to 2))
  }
}
