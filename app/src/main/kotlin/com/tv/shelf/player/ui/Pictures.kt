package com.tv.shelf.player.ui

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.tv.shelf.player.R
import com.tv.shelf.player.app
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.ArtSize
import com.tv.shelf.player.movies.MovieInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** By [com.tv.shelf.player.movies.infoKey]. */
val LocalMovies = compositionLocalOf<Map<String, MovieInfo>> { emptyMap() }

/** TMDB's picture if there is one, otherwise a still from the video. */
@Composable
fun rememberPicture(video: Video, backdrop: String?): Bitmap? {
  val app = LocalContext.current.app
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  var picture by remember(video, backdrop) { mutableStateOf(backdrop?.let { app.art.cached(it, ArtSize.CARD) } ?: app.thumbnails.cached(video)) }
  LaunchedEffect(video, backdrop, lifecycle) {
    // Stops asking for pictures while a video plays, so playback gets the whole network.
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      val art = backdrop?.let { app.art.load(it, ArtSize.CARD) }
      if (art != null) picture = art else if (picture == null) picture = app.thumbnails.load(video)
    }
  }
  return picture
}

/** The picture for a whole screen: TMDB's, or else a still from the video. */
@Composable
fun rememberBackdrop(video: Video, backdrop: String?): Bitmap? {
  val app = LocalContext.current.app
  var picture by remember(video, backdrop) { mutableStateOf(if (backdrop == null) app.thumbnails.cached(video) else app.art.cached(backdrop, ArtSize.CARD)) }
  LaunchedEffect(video, backdrop) {
    val large = backdrop?.let { app.art.load(it, ArtSize.SLIDE) } ?: app.thumbnails.loadLarge(video)
    if (large != null) picture = large
  }
  return picture
}

/** The last film seen up close. The screens that are not about any film have it, out of focus, behind them. */
class Ambience {
  var picture by mutableStateOf<Bitmap?>(null)
  /** Kept while other screens are open, so that Home still shows the same film afterwards. */
  var featured: Featured? = null
}

val LocalAmbience = compositionLocalOf { Ambience() }

internal val vivid = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.3f) })

/** [picture] far out of focus and darkened, so that anything can be read on it. Costs next to nothing, so also slow TVs have it. */
@Composable
fun SoftBackground(picture: Bitmap?, modifier: Modifier = Modifier, shade: Float = 0.6f) {
  if (Look.isMaterial) return Box(modifier.fillMaxSize().background(Night))
  val soft by produceState<ImageBitmap?>(null, picture) {
    if (picture != null) value = withContext(Dispatchers.Default) { soften(picture).asImageBitmap() }
  }
  Box(modifier.fillMaxSize().clipToBounds()) {
    Crossfade(soft, animationSpec = tween(600), label = "background") { shown ->
      if (shown != null) Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = vivid, filterQuality = FilterQuality.High)
    }
    Box(Modifier.fillMaxSize().background(Night.copy(alpha = shade)))
  }
}

@Composable
fun AmbientBackground(modifier: Modifier = Modifier, shade: Float = 0.62f) {
  val ambience = LocalAmbience.current
  // There is no film yet on the first day.
  val picture = ambience.picture ?: ImageBitmap.imageResource(R.drawable.lanterns).let { remember(it) { it.asAndroidBitmap() } }
  SoftBackground(picture, modifier, shade)
}

/** Lets what scrolls up fade away before it gets under the clock of a phone. Not there while [isScrolled] is false, so a picture at the top stays clear. */
@Composable
fun TopEdge(isScrolled: Boolean) {
  val height = LocalLayout.current.safeTop
  if (height == 0.dp) return
  val light by animateFloatAsState(if (isScrolled) 1f else 0f, tween(200), label = "edge")
  Box(Modifier.fillMaxWidth().height(height + 14.dp).graphicsLayer { alpha = light }.background(Brush.verticalGradient(0f to Night, 0.6f to Night.copy(alpha = 0.86f), 1f to Color.Transparent)))
}

@Composable
fun FullPicture(picture: ImageBitmap, modifier: Modifier = Modifier) = Image(picture, null, modifier.fillMaxSize(), contentScale = ContentScale.Crop)

/** Darkens [this] edge to edge towards where text will be. */
fun shadeOf(alpha: Float): Color = (if (Look.isMaterial) Night else Color(0xFF08090C)).copy(alpha = alpha)

private const val SOFT_WIDTH = 64
private const val SOFT_RADIUS = 4

/** A tiny copy with all detail gone. Stretched over a screen it looks like the picture through frosted glass. */
fun soften(picture: Bitmap): Bitmap {
  val height = (SOFT_WIDTH * picture.height / picture.width).coerceIn(1, SOFT_WIDTH * 2)
  // In two steps: straight down to this size most of the picture would not count at all.
  val small = picture.scale(SOFT_WIDTH * 4, height * 4).scale(SOFT_WIDTH, height)
  val pixels = IntArray(SOFT_WIDTH * height)
  small.getPixels(pixels, 0, SOFT_WIDTH, 0, 0, SOFT_WIDTH, height)
  // Three times a plain average is as good as a real blur.
  repeat(3) { blur(pixels, SOFT_WIDTH, height, SOFT_RADIUS) }
  return Bitmap.createBitmap(pixels, SOFT_WIDTH, height, Bitmap.Config.ARGB_8888)
}

/** Replaces every pixel by the average of those up to [radius] away, first along the rows, then along the columns. */
internal fun blur(pixels: IntArray, width: Int, height: Int, radius: Int) {
  fun line(start: Int, step: Int, count: Int) {
    val before = IntArray(count) { pixels[start + it * step] }
    for (i in 0 until count) {
      var r = 0
      var g = 0
      var b = 0
      for (j in i - radius..i + radius) {
        // Beyond the edge the picture goes on as it ends.
        val pixel = before[j.coerceIn(0, count - 1)]
        r += pixel shr 16 and 0xFF
        g += pixel shr 8 and 0xFF
        b += pixel and 0xFF
      }
      val n = 2 * radius + 1
      pixels[start + i * step] = (0xFF shl 24) or (r / n shl 16) or (g / n shl 8) or b / n
    }
  }
  for (y in 0 until height) line(y * width, 1, width)
  for (x in 0 until width) line(x, width, height)
}
