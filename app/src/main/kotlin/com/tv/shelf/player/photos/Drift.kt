package com.tv.shelf.player.photos

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Where a photo is: how much larger than when it just fits, and how far from the middle, in pixels. */
data class Place(val scale: Float, val x: Float, val y: Float)

/** The slow way of a photo over the screen during a slideshow. Every photo has one of its own: somewhere else, in another direction, closer or further away. */
class Drift(random: Random = Random) {
  private val angle = random.nextDouble(2 * PI)
  /** Which part of a photo that is larger than the screen, from -1 to 1. */
  private val partX = random.nextDouble(-1.0, 1.0).toFloat()
  private val partY = random.nextDouble(-1.0, 1.0).toFloat()
  private val isComingCloser = random.nextBoolean()

  /**
   * [time] goes from 0 to 1. The photo has [width] by [height] when it just fits into the room. It covers the room all the
   * time, if it is not so narrow or so flat that hardly anything of it would be left to see.
   */
  fun at(time: Float, width: Float, height: Float, roomWidth: Float, roomHeight: Float): Place {
    val cover = maxOf(roomWidth / width, roomHeight / height).coerceAtMost(MOST)
    val closer = if (isComingCloser) time else 1 - time
    // What lies outside of the room on each side, when the photo is furthest away.
    val farX = ((width * cover * LEAST_ZOOM - roomWidth) / 2).coerceAtLeast(0f)
    val farY = ((height * cover * LEAST_ZOOM - roomHeight) / 2).coerceAtLeast(0f)
    val way = minOf(roomWidth, roomHeight) * WAY
    return Place(
      cover * (LEAST_ZOOM + (MOST_ZOOM - LEAST_ZOOM) * closer),
      along(time, cos(angle).toFloat() * way, farX, partX), along(time, sin(angle).toFloat() * way, farY, partY),
    )
  }

  private fun along(time: Float, way: Float, far: Float, part: Float): Float {
    val half = way.coerceIn(-far, far)
    return part * (far - kotlin.math.abs(half)) + half * (2 * time - 1)
  }

  private companion object {
    const val MOST = 1.7f
    const val LEAST_ZOOM = 1.08f
    const val MOST_ZOOM = 1.2f
    /** How far it goes to each side of where it is halfway, as a part of the shorter side of the room. */
    const val WAY = 0.05f
  }
}
