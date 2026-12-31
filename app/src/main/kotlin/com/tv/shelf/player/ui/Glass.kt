package com.tv.shelf.player.ui

import android.content.SharedPreferences
import android.os.Build
import android.view.WindowManager
import androidx.annotation.RequiresApi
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
import androidx.core.content.edit
import com.tv.shelf.player.app
import java.util.function.Consumer
import kotlin.math.roundToInt

/** What a panel is made of: tinted frosted glass, or a [solid] color where the device cannot do that. */
enum class Panel(val tint: Color, val solid: Color) {
  Bar(Color(0x9E262830), Color(0xFF24262E)),
  List(Color(0x99242830), Color(0xFF20232A)),
  Button(Color(0xB83A3C46), Color(0xFF3A3C46)),
  Card(Color(0xA82C2F38), Color(0xFF2A2D35)),
  Menu(Color(0xBD282B34), Color(0xFF2A2D36)),
  /** A film cannot be blurred, so hardly anything of it may show through. */
  OverFilm(Color(0xF0282B34), Color(0xFF2A2D36)),
}

val LocalCanFrost = staticCompositionLocalOf { false }

/**
 * Whether the device can blur what is behind a panel. Before Android 12 it cannot. Later ones say so themselves:
 * no if the maker found them too slow for it, as many TVs, or while they save battery.
 */
@Composable
fun rememberCanFrost(): Boolean = if (Build.VERSION.SDK_INT >= 31) rememberIsBlurEnabled() || LocalContext.current.app.glass.isForced else false

/** Whether the viewer wants frosted glass even where the device advises against it. It may be slow there. */
class GlassChoice(private val saved: SharedPreferences) {
  private var current by mutableStateOf(saved.getBoolean(FORCED, false))
  var isForced: Boolean
    get() = current
    set(value) {
      current = value
      saved.edit { putBoolean(FORCED, value) }
    }

  companion object {
    private const val FORCED = "force-glass"
    /** Nothing before Android 12 can blur at all. */
    val isPossible = Build.VERSION.SDK_INT >= 31
  }
}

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

/** Puts [front] over [behind]. The panels in [front] show what is behind them, blurred. */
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
  val canFrost = LocalCanFrost.current
  // Without anything to blur, over a film or a picture that is out of focus already, the tint is all it takes.
  val behind = LocalBehind.current.takeIf { canFrost }
  val film = LocalFilmStill.current.takeIf { canFrost && behind == null }
  val blurred = rememberGraphicsLayer()
  var position by remember { mutableStateOf(Offset.Zero) }
  val track = if (behind == null && film == null) Modifier else Modifier.onGloballyPositioned { position = it.positionInRoot() }
  return then(track).drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val light = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.22f), 0.35f to Color.White.copy(alpha = 0.05f), 1f to Color.Transparent)
    val edge = Stroke(1.dp.toPx())
    val blur = if (behind == null) null else BlurEffect(BLUR.toPx(), BLUR.toPx(), TileMode.Clamp)
    onDrawBehind {
      val still = film?.value
      if (still != null) clipPath(path) {
        drawRect(Color.Black)
        val from = still.place.topLeft - position
        drawImage(
          still.picture, dstOffset = IntOffset(from.x.roundToInt(), from.y.roundToInt()), dstSize = IntSize(still.place.width.roundToInt(), still.place.height.roundToInt()),
          colorFilter = vivid, filterQuality = FilterQuality.Medium,
        )
        drawRect(if (panel == Panel.OverFilm) Panel.Menu.tint else panel.tint)
      } else if (behind == null) {
        drawPath(path, if (canFrost) panel.tint else panel.solid)
      } else {
        blurred.renderEffect = blur
        blurred.record {
          val from = position - behind.origin
          translate(-from.x, -from.y) { drawLayer(behind.picture) }
        }
        clipPath(path) {
          drawLayer(blurred)
          drawRect(panel.tint)
        }
      }
      // Light that catches the upper edge.
      drawPath(path, light, style = edge)
    }
  }
}

private val BLUR = 24.dp
