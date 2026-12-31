package com.tv.shelf.player

import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.data.episodeName
import com.tv.shelf.player.movies.MovieInfo
import com.tv.shelf.player.ui.blur
import com.tv.shelf.player.ui.breakable
import com.tv.shelf.player.ui.formatMinutes
import com.tv.shelf.player.ui.nameAndYear
import com.tv.shelf.player.ui.status
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the screens say, and the picture behind them. */
class WordsTest {
  private fun video(file: String) = Video("D", "Downloads\\$file", VideoTitle.parse(file), 1, 1)

  @Test fun saysTimesInWholeMinutes() {
    assertEquals("1 min", formatMinutes(1_000))
    assertEquals("42 min", formatMinutes(41 * 60_000 + 1))
    assertEquals("1 h", formatMinutes(60 * 60_000))
    assertEquals("1 h 10 min", formatMinutes(70 * 60_000))
    assertEquals("2 h", formatMinutes(119 * 60_000 + 30_000))
  }

  @Test fun saysHowFarTheViewerIs() {
    assertEquals("42 min left", Progress(70 * 60_000, 112 * 60_000, 0).status())
    assertEquals("Watched", Progress(110 * 60_000, 112 * 60_000, 0).status())
    // Hardly begun.
    assertNull(Progress(5_000, 112 * 60_000, 0).status())
  }

  @Test fun findsTheNameOfAnEpisode() {
    assertEquals("Slack Tide", video("Tidewater.S01E03.Slack.Tide.1080p.mkv").episodeName)
    assertEquals("Slack Tide", video("Tidewater - 1x03 - Slack Tide.mkv").episodeName)
    // The year of the show, not a name.
    assertNull(video("Alice.in.Borderland.S03E02.2020.2160p.mkv").episodeName)
    assertNull(video("Tidewater.S01E03.720p.mkv").episodeName)
    assertNull(video("Night.Ferry.2023.1080p.mkv").episodeName)
  }

  @Test fun tellsNameAndYearApart() {
    assertEquals("Night Ferry" to "2023", nameAndYear(video("Night.Ferry.2023.2160p.mkv"), null))
    assertEquals("Holiday clip" to null, nameAndYear(video("Holiday clip.mp4"), null))
    assertEquals("Nachtboot" to "2022", nameAndYear(video("Night.Ferry.2023.2160p.mkv"), MovieInfo("Nachtboot", 2022, "", null, null, null)))
  }

  @Test fun letsPathsBreakAfterFoldersAndDots() {
    assertEquals("D:\\\u200BDownloads\\\u200BA.\u200Bmkv", breakable("D:\\Downloads\\A.mkv"))
  }

  @Test fun blursWithoutChangingPlainAreas() {
    val plain = IntArray(8 * 6) { 0xFF336699.toInt() }
    val before = plain.copyOf()
    blur(plain, 8, 6, 3)
    assertArrayEquals(before, plain)
  }

  @Test fun blurSpreadsLightEvenly() {
    val pixels = IntArray(9 * 9) { 0xFF000000.toInt() }
    pixels[4 * 9 + 4] = 0xFFFFFFFF.toInt()
    blur(pixels, 9, 9, 1)
    // The nine around the middle share it, all others stay dark and opaque.
    val lit = pixels.indices.filter { pixels[it] and 0xFF > 0 }
    assertEquals(listOf(30, 31, 32, 39, 40, 41, 48, 49, 50), lit)
    assertTrue(pixels.all { it ushr 24 == 0xFF })
    // White stays without a tint: every channel gets its ninth.
    assertTrue(lit.all { pixels[it] == 0xFF1C1C1C.toInt() })
  }
}
