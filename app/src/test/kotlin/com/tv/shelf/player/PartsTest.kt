package com.tv.shelf.player

import com.tv.shelf.player.player.Part
import com.tv.shelf.player.player.Parts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PartsTest {
  private val minute = 60_000L
  private val whole = 45 * minute
  private fun parts(vararg chapters: Pair<String, LongRange>) = Parts.of(chapters.map { (name, at) -> name to Part(at.first * 1_000, at.last * 1_000) }, whole)

  @Test fun findsTheIntroAndTheCredits() {
    assertEquals(Parts(Part(120_000, 210_000), 2_580_000), parts("Prologue" to 0L..120L, "Intro" to 120L..210L, "Part A" to 210L..2580L, "End Credits" to 2580L..2700L))
    listOf("OP", "Opening Credits", "Main Title", "Theme Song", "intro start").forEach { assertEquals(it, Part(0, 90_000), parts(it to 0L..90L).intro) }
    listOf("Recap", "Previously on Show", "Previously").forEach { assertEquals(it, Part(0, 60_000), parts(it to 0L..60L, "Intro" to 60L..150L).recap) }
    listOf("Ending", "ED", "Credits", "Outro", "Closing Credits", "Credits start").forEach { assertEquals(it, 2_600_000L, parts(it to 2600L..2690L).creditsAt) }
    // A look at the next episode after them does not count, but another scene does.
    assertEquals(2_580_000L, parts("Ending" to 2580L..2670L, "Preview" to 2670L..2700L).creditsAt)
    assertEquals(Parts(credits = Part(2_400_000, 2_490_000)), parts("Ending" to 2400L..2490L, "Part C" to 2490L..2700L))
  }

  @Test fun isNotFooledByNames() {
    assertEquals(Parts(), parts("Chapter 1" to 0L..90L, "Operation" to 90L..180L, "Edward" to 2600L..2700L, "Endless" to 2650L..2700L))
    assertEquals(Parts(), parts("Opening Night" to 0L..90L, "End Game" to 2600L..2650L, "Ending the War" to 2650L..2700L))
    // A scene of that name: too long, or in the wrong place.
    assertEquals(Parts(), parts("Opening" to 0L..600L, "Credits" to 0L..60L, "Recap" to 2000L..2060L, "Recapture" to 0L..60L, "Intro" to 2000L..2060L))
    assertEquals(Parts(), Parts.of(listOf("Intro" to Part(0, 60_000)), 0))
  }

  @Test fun learnsOnlyFromWhatFits() {
    assertTrue(Parts.looksLikeIntro(Part(30_000, 120_000), whole))
    listOf(Part(30_000, 40_000), Part(0, 5 * minute), Part(20 * minute, 21 * minute), Part(60_000, 30_000)).forEach { assertFalse("$it", Parts.looksLikeIntro(it, whole)) }
    assertTrue(Parts.looksLikeCredits(90_000, whole))
    listOf(3_000L, 5 * minute).forEach { assertFalse("$it", Parts.looksLikeCredits(it, whole)) }
    assertFalse(Parts.looksLikeCredits(200_000, 25 * minute))
  }
}
