package com.tv.shelf.player

import com.tv.shelf.player.player.FilmSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmSizeTest {
  @Test fun zoomsInStepsFromWhereItIs() {
    val size = FilmSize().apply { full = 1.344f }
    size.zoomIn()
    assertEquals("105%", size.name)
    repeat(3) { size.zoomIn() }
    assertEquals("120%", size.name)
    repeat(4) { size.zoomOut() }
    // All the way back is the same as never having zoomed.
    assertTrue(size.isFit)
    assertFalse(size.canZoomOut)
    size.crop()
    assertEquals(1.344f, size.zoom)
    size.zoomIn()
    assertEquals("135%", size.name)
    size.crop()
    size.zoomOut()
    assertEquals("130%", size.name)
  }

  @Test fun cropFollowsTheFilm() {
    val size = FilmSize().apply { crop(); full = 1.344f }
    size.full = 1f
    assertEquals(1f, size.zoom)
    assertTrue(size.isCrop)
  }

  @Test fun pinchingFindsItsPlace() {
    val size = FilmSize().apply { full = 1.344f }
    fun pinched(to: Float) = size.run { zoomTo(to); snap(); name }
    assertEquals("Fit", pinched(1.02f))
    assertEquals("Fit", pinched(0.5f))
    assertEquals("Crop", pinched(1.33f))
    assertEquals("160%", pinched(1.6f))
    assertEquals("300%", pinched(9f))
  }

  @Test fun switchesBetweenFitAndCrop() {
    val size = FilmSize().apply { full = 1.3f }
    size.next()
    assertTrue(size.isCrop)
    size.next()
    assertTrue(size.isFit)
    size.zoomTo(1.5f)
    size.next()
    assertTrue(size.isFit)
  }
}
