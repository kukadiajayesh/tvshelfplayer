package com.tv.shelf.player

import com.tv.shelf.player.ui.canBeTakenApart
import com.tv.shelf.player.ui.commonLetters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MorphTest {
  private fun shared(a: String, b: String) = commonLetters(a, b).onEach { (i, j) -> assertEquals(a[i], b[j]) }.map { a[it.first] }.joinToString("")

  @Test fun keepsLettersInTheirOrder() {
    assertEquals("Runner", shared("Runner", "Runner"))
    assertEquals("", shared("Low", "Tidy"))
    assertEquals("unn", shared("Hanuman Ansh", "Runner"))
    // Spaces cannot be seen moving.
    assertEquals("ab", shared("a b", "a b"))
    assertEquals("", shared("", "Runner"))
    val places = commonLetters("2026 · ★ 7.7 · 1080p, 8.2 GB", "2026 · ★ 8.0 · 4K, 92.8 GB")
    assertEquals(places, places.sortedWith(compareBy({ it.first }, { it.second })))
    assertTrue(places.take(4).all { it.first == it.second })
  }

  @Test fun leavesOtherScriptsWhole() {
    assertTrue(canBeTakenApart("Amélie, 2001 · ★ 8.3"))
    assertFalse(canBeTakenApart("हनुमान"))
    assertFalse(canBeTakenApart("Film 🎬"))
  }
}
