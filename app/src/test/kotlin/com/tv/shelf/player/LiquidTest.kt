package com.tv.shelf.player

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Outline
import com.tv.shelf.player.ui.dropOf
import org.junit.Assert.assertEquals
import org.junit.Test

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
}
