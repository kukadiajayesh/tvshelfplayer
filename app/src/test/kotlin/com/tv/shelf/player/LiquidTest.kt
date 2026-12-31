package com.tv.shelf.player

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Outline
import com.tv.shelf.player.ui.dropOf
import org.junit.Assert.assertEquals
import org.junit.Test

class LiquidTest {
  private fun rim(width: Float, height: Float, corner: Float) = Rect(0f, 0f, width, height).let { place ->
    dropOf(Outline.Rounded(RoundRect(place, CornerRadius(corner))), place.size, widestRim = 36f)!!.also { assertEquals(List(4) { corner }, it.corners) }.rim
  }

  @Test fun curvesOnlyTheEdge() {
    assertEquals(36f, rim(600f, 400f, corner = 52f))
    // Further in than the corners are round, there would be a crease.
    assertEquals(28f, rim(600f, 400f, corner = 28f))
    // From both sides of a thin one it meets in the middle.
    assertEquals(20f, rim(200f, 40f, corner = 20f))
  }

  @Test fun neverHasNoEdgeAtAll() {
    val place = Rect(0f, 0f, 600f, 400f)
    assertEquals(1f, dropOf(Outline.Rectangle(place), place.size, widestRim = 36f)!!.rim)
    assertEquals(1f, rim(0f, 0f, corner = 0f))
  }
}
