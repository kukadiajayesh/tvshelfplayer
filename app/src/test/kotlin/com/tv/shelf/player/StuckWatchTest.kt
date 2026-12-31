package com.tv.shelf.player

import com.tv.shelf.player.player.StuckWatch
import org.junit.Assert.assertEquals
import org.junit.Test

class StuckWatchTest {
  private fun StuckWatch.stand(seconds: Int, shouldPlay: Boolean = true, bufferedMs: Long = 50_000) = (1..seconds).map { tick(shouldPlay, 480_512, bufferedMs) }.filter { it > 0 }

  @Test fun noticesAVideoThatStandsStill() = assertEquals(listOf(1), StuckWatch().stand(5))

  @Test fun givesUpAfterAFewAttempts() = assertEquals(listOf(1, 2, 3), StuckWatch().stand(60))

  @Test fun leavesPausedAndLoadingVideosAlone() {
    assertEquals(emptyList<Int>(), StuckWatch().stand(60, shouldPlay = false))
    assertEquals(emptyList<Int>(), StuckWatch().stand(60, bufferedMs = 2_000))
  }

  @Test fun startsOverOnceItHasPlayedForAWhile() {
    val watch = StuckWatch()
    watch.stand(60)
    (1..29).forEach { watch.tick(true, it * 1_000L, 50_000) }
    assertEquals(emptyList<Int>(), watch.stand(4))
    (1..31).forEach { watch.tick(true, it * 1_000L, 50_000) }
    assertEquals(listOf(1), watch.stand(5))
  }
}
