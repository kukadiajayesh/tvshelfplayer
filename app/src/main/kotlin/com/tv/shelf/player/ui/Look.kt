package com.tv.shelf.player.ui

import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.core.content.edit

/**
 * Which of the two designs the app has now: panels of glass over the picture of a film, or Material 3 Expressive.
 * Compose follows a change wherever this is read, so also through the colors and styles in Theme.kt.
 */
object Look {
  var isMaterial by mutableStateOf(false)
    internal set
  /** Whether glass is clear and, if the device can do that, bends what is behind it. Otherwise it is frosted. Material has neither. */
  var isLiquid by mutableStateOf(false)
    internal set
}

/** The colors that only Material has. Those that both designs have are in Theme.kt. */
object Warm {
  val Low = Color(0xFF241F17)
  val Raised = Color(0xFF2E2921)
  val High = Color(0xFF3A342B)
  /** The one of several that is chosen, while the selection is somewhere else. */
  val Chosen = Color(0xFF54442A)
  val Fresh = Color(0xFF1B4F40)
  val OnFresh = Color(0xFFB6F0DA)
  val Bad = Color(0xFF7A2A1E)
  val OnBad = Color(0xFFFFDAD3)
}

/** What the viewer has chosen about the looks of the app. */
class LookChoice(private val saved: SharedPreferences) {
  var isMaterial: Boolean
    get() = Look.isMaterial
    set(value) {
      Look.isMaterial = value
      saved.edit { putBoolean(MATERIAL, value) }
    }

  var isLiquid: Boolean
    get() = Look.isLiquid
    set(value) {
      Look.isLiquid = value
      saved.edit { putBoolean(LIQUID, value) }
    }

  private var hasSolidPanels by mutableStateOf(saved.getBoolean(SOLID, false))
  /** For a TV that is too slow to draw what is behind a panel. Only for this device. */
  var isSolid: Boolean
    get() = hasSolidPanels
    set(value) {
      hasSolidPanels = value
      saved.edit { putBoolean(SOLID, value) }
    }

  /** They may also be chosen on another device of the viewer. Android forgets a listener that nobody keeps. */
  private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> load() }

  init {
    // Once there was a setting to turn glass on. Now a TV always has it, unless the viewer chooses solid panels.
    if (saved.contains(FORCED)) saved.edit { remove(FORCED) }
    load()
    saved.registerOnSharedPreferenceChangeListener(listener)
  }

  private fun load() {
    Look.isMaterial = saved.getBoolean(MATERIAL, false)
    Look.isLiquid = canBlur && saved.getBoolean(LIQUID, false)
  }

  companion object {
    private const val FORCED = "force-glass"
    private const val MATERIAL = "material"
    private const val SOLID = "solid-panels"
    private const val LIQUID = "liquid-glass"
    /** Nothing before Android 12 can blur at all. */
    val canBlur = Build.VERSION.SDK_INT >= 31
    /** The lens of liquid glass needs Android 13. Before that it is only clear. */
    val canBend = Build.VERSION.SDK_INT >= 33
  }
}

/** For the rows of a list. In Material each has a surface of its own, and only the corners of the whole list are large. */
fun rowShape(index: Int, count: Int): CornerBasedShape {
  if (!Look.isMaterial) return RoundedCornerShape(20.dp)
  val top = if (index == 0) 24.dp else 6.dp
  val bottom = if (index == count - 1) 24.dp else 6.dp
  return RoundedCornerShape(top, top, bottom, bottom)
}

/** The corners of [shape], on their way to [target] on all four of them: at 0 as they are, at 1 there. */
internal fun DrawScope.morphed(shape: CornerBasedShape, target: Dp, progress: Float): RoundRect {
  val most = size.minDimension / 2
  val end = target.toPx().coerceAtMost(most)
  // A bouncy spring goes past its end, but there is no corner below zero.
  fun corner(from: Float) = CornerRadius(lerp(from.coerceAtMost(most), end, progress).coerceIn(0f, most))
  return RoundRect(
    0f, 0f, size.width, size.height,
    corner(shape.topStart.toPx(size, this)), corner(shape.topEnd.toPx(size, this)), corner(shape.bottomEnd.toPx(size, this)), corner(shape.bottomStart.toPx(size, this)),
  )
}

/** The selection in Material: a ring around [around] with a little room in between, which can be seen from a sofa on any picture. */
internal fun DrawScope.drawRing(around: RoundRect, alpha: Float) {
  if (alpha <= 0f) return
  fun ring(distance: Dp, color: Color) {
    val out = distance.toPx()
    fun CornerRadius.larger() = CornerRadius(x + out, y + out)
    val path = Path().apply {
      addRoundRect(RoundRect(
        around.left - out, around.top - out, around.right + out, around.bottom + out,
        around.topLeftCornerRadius.larger(), around.topRightCornerRadius.larger(), around.bottomRightCornerRadius.larger(), around.bottomLeftCornerRadius.larger(),
      ))
    }
    drawPath(path, color, alpha.coerceAtMost(1f), Stroke(3.dp.toPx()))
  }
  ring(1.5.dp, Night)
  ring(4.5.dp, Lit)
}

/** How far something is, as a wave that has come [fraction] of the way. What is left is a straight, paler line. */
internal fun DrawScope.drawWave(fraction: Float, topLeft: Offset, size: Size, thickness: Dp, isFlat: Boolean = false) {
  val line = thickness.toPx()
  val y = topLeft.y + size.height / 2
  val start = topLeft.x + line / 2
  val end = topLeft.x + size.width - line / 2
  val reached = start + (end - start) * fraction.coerceIn(0f, 1f)
  val rest = reached + line * 2
  if (rest < end) drawLine(Ink.copy(alpha = 0.42f), Offset(rest, y), Offset(end, y), line, StrokeCap.Round)
  if (isFlat || reached - start < line) return drawLine(Lit, Offset(start, y), Offset(reached.coerceAtLeast(start + 0.1f), y), line, StrokeCap.Round)
  val height = (size.height - line) / 2
  val half = 5 * line / 2
  val path = Path().apply {
    moveTo(start, y)
    var x = start
    var up = true
    while (x < reached) {
      val next = (x + half).coerceAtMost(reached)
      // A last piece that is cut short is flatter too.
      quadraticTo((x + next) / 2, y + (if (up) -2 else 2) * height * (next - x) / half, next, y)
      up = !up
      x = next
    }
  }
  drawPath(path, Lit, style = Stroke(line, cap = StrokeCap.Round))
}
