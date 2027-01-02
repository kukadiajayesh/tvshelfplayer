package com.tv.shelf.player.ui

import android.os.Build
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tv.shelf.player.app
import java.util.function.Consumer
import kotlin.math.roundToInt

/**
 * What a panel is made of: frosted glass with a [tint], or a [solid] color where the device cannot do that. In Material it is a [warm] one.
 * Liquid glass is described in Liquid.kt.
 */
enum class Panel(val tint: Color, val solid: Color, val warm: Color) {
  Bar(Color(0x9E262830), Color(0xFF24262E), Warm.High),
  List(Color(0x99242830), Color(0xFF20232A), Warm.Low),
  Button(Color(0xB83A3C46), Color(0xFF3A3C46), Warm.High),
  Card(Color(0xA82C2F38), Color(0xFF2A2D35), Warm.Raised),
  Menu(Color(0xBD282B34), Color(0xFF2A2D36), Warm.High),
  /** A film cannot be blurred, so hardly anything of it may show through. */
  OverFilm(Color(0xF0282B34), Color(0xFF2A2D36), Color(0xF03A342B));

  /** For what is not made of glass anyway. */
  val fill get() = if (Look.isMaterial) warm else solid
}

val LocalCanFrost = staticCompositionLocalOf { false }

/**
 * Whether the device can blur what is behind a panel. Before Android 12 it cannot. Later ones say so themselves:
 * no if the maker found them too slow for it, as many TVs, or while they save battery. On a TV the viewer decides.
 */
@Composable
fun rememberCanFrost(): Boolean = if (Build.VERSION.SDK_INT >= 31) rememberIsBlurEnabled() || LocalContext.current.run { isTv && !app.look.isSolid } else false

@RequiresApi(31)
@Composable
private fun rememberIsBlurEnabled(): Boolean {
  val context = LocalContext.current
  val windows = remember(context) { context.getSystemService(WindowManager::class.java) }
  var isEnabled by remember(windows) { mutableStateOf(windows.isCrossWindowBlurEnabled) }
  DisposableEffect(windows) {
    val listener = Consumer<Boolean> { isEnabled = it }
    windows.addCrossWindowBlurEnabledListener(listener)
    onDispose { windows.removeCrossWindowBlurEnabledListener(listener) }
  }
  return isEnabled
}

/** A playing film out of focus, and where on the screen it is. */
class FilmStill(val picture: ImageBitmap, val place: Rect)

/**
 * For panels over a playing film. The film is not drawn by the app, so there is nothing to blur but small stills of it.
 * Without one a panel is only tinted. The value is only read while drawing.
 */
val LocalFilmStill = staticCompositionLocalOf<State<FilmStill?>?> { null }

private class Behind(val picture: GraphicsLayer) {
  var origin by mutableStateOf(Offset.Zero)
}

private val LocalBehind = compositionLocalOf<Behind?> { null }

/** Puts [front] over [behind]. The panels in [front] show what is behind them, through frosted or liquid glass. */
@Composable
fun Layered(behind: @Composable BoxScope.() -> Unit, modifier: Modifier = Modifier, front: @Composable BoxScope.() -> Unit) {
  val layer = rememberGraphicsLayer()
  val below = remember(layer) { Behind(layer) }
  val keep = if (!LocalCanFrost.current) Modifier else Modifier
    .onGloballyPositioned { below.origin = it.positionInRoot() }
    .drawWithContent {
      layer.record { this@drawWithContent.drawContent() }
      drawLayer(layer)
    }
  Box(modifier) {
    Box(Modifier.matchParentSize().then(keep), content = behind)
    CompositionLocalProvider(LocalBehind provides below) { front() }
  }
}

/** Draws a panel behind the content. What sticks out of it, such as a selected row, is not cut off. */
@Composable
fun Modifier.panel(panel: Panel, shape: Shape): Modifier {
  if (Look.isMaterial) return background(panel.warm, shape)
  val canFrost = LocalCanFrost.current
  val isLiquid = canFrost && Look.isLiquid
  // Without anything to blur, over a film or a picture that is out of focus already, the tint is all it takes.
  val behind = LocalBehind.current.takeIf { canFrost }
  val film = LocalFilmStill.current.takeIf { canFrost && behind == null }
  val seen = rememberGraphicsLayer()
  var position by remember { mutableStateOf(Offset.Zero) }
  val track = if (behind == null && film == null) Modifier else Modifier.onGloballyPositioned { position = it.positionInRoot() }
  return then(track).drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val lens = if (Build.VERSION.SDK_INT >= 33 && isLiquid && (behind != null || film != null)) liquid(panel, outline, size, isSoft = behind == null) else null
    val clear = if (Build.VERSION.SDK_INT in 31..32 && isLiquid && (behind != null || film != null)) clear(panel, isSoft = behind == null) else null
    val edge = Stroke((if (clear != null) 1.5.dp else 1.dp).toPx())
    val effect = lens ?: clear ?: if (behind == null) null else BlurEffect(BLUR.toPx(), BLUR.toPx(), TileMode.Clamp)
    val light = Brush.verticalGradient(*if (lens != null) LENS_EDGE else if (isLiquid) LIQUID_EDGE else FROSTED_EDGE)
    // Liquid glass has a tone of its own.
    val tint = if (lens != null || clear != null) Color.Transparent else if (film != null && panel == Panel.OverFilm) Panel.Menu.tint else panel.tint
    onDrawBehind {
      val still = film?.value
      if (behind == null && still == null) drawPath(path, if (canFrost) panel.tint else panel.solid)
      else {
        seen.renderEffect = effect
        seen.record {
          if (still != null) {
            drawRect(Color.Black)
            val from = still.place.topLeft - position
            drawImage(
              still.picture, dstOffset = IntOffset(from.x.roundToInt(), from.y.roundToInt()), dstSize = IntSize(still.place.width.roundToInt(), still.place.height.roundToInt()),
              colorFilter = vivid.takeIf { lens == null && clear == null }, filterQuality = FilterQuality.Medium,
            )
          } else if (behind != null) {
            val from = position - behind.origin
            translate(-from.x, -from.y) { drawLayer(behind.picture) }
          }
        }
        clipPath(path) {
          drawLayer(seen)
          drawRect(tint)
          if (clear != null) drawRect(SHINE)
        }
      }
      // Light that catches the edge.
      drawPath(path, light, style = edge)
    }
  }
}

private val BLUR = 24.dp

/** What the upper half of liquid glass reflects, where there is no lens to draw that. */
private val SHINE = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.08f), 0.5f to Color.Transparent)

/** On frosted glass only the upper edge catches the light. */
private val FROSTED_EDGE = arrayOf(0f to Color.White.copy(alpha = 0.22f), 0.35f to Color.White.copy(alpha = 0.05f), 1f to Color.Transparent)
/** The lens draws most of the light itself. */
private val LENS_EDGE = arrayOf(0f to Color.White.copy(alpha = 0.24f), 0.3f to Color.White.copy(alpha = 0.07f), 1f to Color.White.copy(alpha = 0.07f))
/** Liquid glass without the lens, or with nothing behind it to bend. The lower edge catches some light too. */
private val LIQUID_EDGE = arrayOf(0f to Color.White.copy(alpha = 0.5f), 0.4f to Color.White.copy(alpha = 0.1f), 0.7f to Color.White.copy(alpha = 0.08f), 1f to Color.White.copy(alpha = 0.3f))
