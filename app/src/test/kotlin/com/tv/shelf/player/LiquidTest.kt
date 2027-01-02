package com.tv.shelf.player

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Outline
import com.tv.shelf.player.ui.CLEAR_TONE
import com.tv.shelf.player.ui.dropOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class LiquidTest {
  private fun unit(width: Float, height: Float, corner: Float) = Rect(0f, 0f, width, height).let { place ->
    dropOf(Outline.Rounded(RoundRect(place, CornerRadius(corner))), place.size, tallest = 176f)!!.also { assertEquals(List(4) { corner }, it.corners) }.unit
  }

  @Test fun measuresARimByTheSizeOfTheGlass() {
    // 120 units are the height of a control.
    assertEquals(1f, unit(400f, 120f, corner = 60f))
    assertEquals(1f, unit(120f, 400f, corner = 60f))
    // Beyond that the rim does not grow with a panel.
    assertEquals(176f / 120, unit(600f, 400f, corner = 52f))
    assertEquals(176f / 120, unit(6000f, 4000f, corner = 52f))
  }

  @Test fun copesWithNothingAtAll() {
    assertEquals(1f / 120, unit(0f, 0f, corner = 0f))
    val place = Rect(0f, 0f, 600f, 400f)
    assertEquals(List(4) { 0f }, dropOf(Outline.Rectangle(place), place.size, tallest = 176f)!!.corners)
  }

  @Test fun leavesWhiteTextReadableOnClearGlass() {
    fun seen(color: List<Float>) = (0..2).map { row -> ((0..2).sumOf { (CLEAR_TONE[row * 5 + it] * color[it]).toDouble() } + CLEAR_TONE[row * 5 + 4] / 255).coerceIn(0.0, 1.0) }
    fun contrast(color: List<Double>) = 1.05 / (0.05 + listOf(0.2126, 0.7152, 0.0722).zip(color) { w, c -> w * (if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)) }.sum())
    val steps = listOf(0f, 0.5f, 1f)
    for (r in steps) for (g in steps) for (b in steps) assertTrue("$r $g $b", contrast(seen(listOf(r, g, b))) >= 4.5)
    // Black is lifted, and a brighter picture still looks brighter.
    val grays = steps.map { seen(listOf(it, it, it)).first() }
    assertTrue(grays[0] > 0.05 && grays[0] < grays[1] && grays[1] < grays[2])
  }
}
