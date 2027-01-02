package com.tv.shelf.player.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.tv.shelf.player.app
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.ArtSize
import com.tv.shelf.player.movies.MovieInfo
import com.tv.shelf.player.movies.infoKey

private const val MAX_FILMS = 5
private const val FILM_MS = 8_000L

/**
 * The newest films, shown large. Kept outside the list, so scrolling away and back changes nothing.
 * When there are other films than [before], the one on show stays, and the pictures that are there already.
 */
class Featured(val all: List<Video>, before: Featured? = null) {
  private val pictures = mutableStateMapOf<String, Bitmap>()
  /** The films whose picture came from TMDB, with its address there. */
  private val art = mutableMapOf<String, String>()
  private var currentId by mutableStateOf<String?>(null)
  /** How much of its time the current film has had, from 0 to 1. Only read while drawing. */
  var elapsed by mutableFloatStateOf(0f)

  init {
    if (before != null) {
      all.forEach { film ->
        before.pictures[film.id]?.let { pictures[film.id] = it }
        before.art[film.id]?.let { art[film.id] = it }
      }
      currentId = before.current?.id
    }
  }

  /** Only films with a picture, because that is most of it. Until the first is ready, one without. */
  val films: List<Video> get() = all.filter { it.id in pictures }.take(MAX_FILMS).ifEmpty { all.take(1) }
  val index: Int get() = films.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
  val current: Video? get() = films.getOrNull(index)

  fun picture(video: Video): Bitmap? = pictures[video.id]
  fun show(video: Video) { currentId = video.id }
  /** The next film for 1, the one before for -1. */
  fun move(by: Int) { films.takeIf { it.isNotEmpty() }?.let { show(it[(index + by).mod(it.size)]) } }

  /** The addresses of TMDB's pictures for these films, as far as known. */
  fun backdrops(movies: Map<String, MovieInfo>): Map<String, String> =
    all.mapNotNull { film -> movies[film.infoKey]?.backdrop?.let { film.id to it } }.toMap()

  /** Finds the pictures, and replaces a still once TMDB's picture is known. */
  suspend fun loadPictures(backdrop: (Video) -> String?, loadArt: suspend (String) -> Bitmap?, loadStill: suspend (Video) -> Bitmap?) {
    var filled = 0
    for (film in all) {
      if (filled >= MAX_FILMS) return
      val path = backdrop(film)
      if (path != null && art[film.id] != path) loadArt(path)?.let {
        pictures[film.id] = it
        art[film.id] = path
      }
      if (film.id !in pictures) loadStill(film)?.let { pictures[film.id] = it }
      if (film.id in pictures) filled++
    }
  }
}

/** Calls [onNext] when the current film has been there long enough. Every change of film, by whomever, starts the time again. */
@Composable
fun AutoAdvance(featured: Featured, isPaused: Boolean, onNext: () -> Unit) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val next by rememberUpdatedState(onNext)
  val isRunning = !isPaused && featured.films.size > 1
  LaunchedEffect(featured, featured.current?.id, isRunning, lifecycle) {
    featured.elapsed = 0f
    // Whoever has switched off animations does not want things to move by themselves.
    if (!isRunning || !ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      // With every frame, or it would be seen to move in steps. Only what shows it is drawn again for that.
      val begin = withFrameMillis { it }
      while (featured.elapsed < 1f) featured.elapsed = ((withFrameMillis { it } - begin) / FILM_MS.toFloat()).coerceAtMost(1f)
      next()
    }
  }
}

/** Fills up while the film [isCurrent]: white over a paler line. */
fun DrawScope.drawElapsed(featured: Featured, isCurrent: Boolean, topLeft: Offset, size: Size) {
  val round = CornerRadius(size.height / 2)
  drawRoundRect(Ink.copy(alpha = 0.5f), topLeft, size, round)
  if (isCurrent && featured.elapsed > 0f) drawRoundRect(Lit, topLeft, size.copy(width = (size.width * featured.elapsed).coerceAtLeast(size.height)), round)
}

/** The same as a border of a picture with [corner]s, clockwise from the middle of the upper edge. */
fun Modifier.elapsedBorder(featured: Featured, corner: Dp, width: Dp = 3.dp): Modifier = drawWithCache {
  val line = Stroke(width.toPx(), cap = StrokeCap.Round)
  val edge = width.toPx() / 2
  val round = (corner.toPx() - edge).coerceAtLeast(0f)
  val (right, bottom) = size.width - edge to size.height - edge
  val around = Path().apply {
    moveTo(size.width / 2, edge)
    lineTo(right - round, edge)
    arcTo(Rect(right - 2 * round, edge, right, edge + 2 * round), -90f, 90f, false)
    lineTo(right, bottom - round)
    arcTo(Rect(right - 2 * round, bottom - 2 * round, right, bottom), 0f, 90f, false)
    lineTo(edge + round, bottom)
    arcTo(Rect(edge, bottom - 2 * round, edge + 2 * round, bottom), 90f, 90f, false)
    lineTo(edge, edge + round)
    arcTo(Rect(edge, edge, edge + 2 * round, edge + 2 * round), 180f, 90f, false)
    close()
  }
  val measure = PathMeasure().apply { setPath(around, false) }
  val done = Path()
  onDrawWithContent {
    drawContent()
    drawPath(around, Night.copy(alpha = 0.55f), style = line)
    drawPath(around, Ink.copy(alpha = 0.38f), style = line)
    done.reset()
    if (featured.elapsed > 0f && measure.getSegment(0f, measure.length * featured.elapsed, done)) drawPath(done, Lit, style = line)
  }
}

@Composable
fun LoadPictures(featured: Featured) {
  val app = LocalContext.current.app
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  // Not all movies: during the first lookup those change every second, and loading would never get far.
  val backdrops = featured.backdrops(LocalMovies.current)
  LaunchedEffect(featured, backdrops, lifecycle) {
    // Like the cards: nothing is fetched while a video plays.
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      featured.loadPictures({ backdrops[it.id] }, { app.art.load(it, ArtSize.SLIDE) }, app.thumbnails::loadLarge)
    }
  }
  val ambience = LocalAmbience.current
  val picture = featured.current?.let(featured::picture)
  LaunchedEffect(picture) { if (picture != null) ambience.picture = picture }
}

private const val CORNER_WIDTH = 0.44f

/** How wide the words beside a [CornerPicture] may be. */
val besidePicture: Dp @Composable get() = (LocalLayout.current.width * (1 - CORNER_WIDTH) - EdgeH - 20.dp).coerceAtMost(480.dp)

/** In Material a picture does not lie behind the words but in the upper right corner, up to [bottom] of the height. */
@Composable
fun BoxScope.CornerPicture(picture: ImageBitmap?, bottom: Float) {
  Box(Modifier.fillMaxSize().background(Night))
  if (picture != null) Image(
    picture, null, Modifier.align(Alignment.TopEnd).fillMaxWidth(CORNER_WIDTH).fillMaxHeight(bottom).clip(RoundedCornerShape(bottomStart = 72.dp)), contentScale = ContentScale.Crop,
  )
}

/** The picture of the featured film over the whole screen. Once the viewer has moved on to the lists, [isFar], it goes out of focus. */
@Composable
fun FeaturedBackdrop(featured: Featured, isFar: () -> Boolean) {
  val film = featured.current ?: return
  val far = animateFloatAsState(if (isFar()) 1f else 0f, tween(450), label = "far")
  // Nothing of the sharp picture is left to see then, and a TV has better things to do.
  val isCovered by remember { derivedStateOf { far.value == 1f } }
  Box(Modifier.fillMaxSize()) {
    if (!isCovered) {
      Crossfade(film, animationSpec = tween(450), label = "film") { shown ->
        val picture = featured.picture(shown)
        if (picture != null) FullPicture(remember(picture) { picture.asImageBitmap() })
      }
      // Dark where the words are: on the left, under the bar at the top, and where the lists begin.
      Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to shadeOf(0.9f), 0.34f to shadeOf(0.78f), 0.52f to shadeOf(0.42f), 0.76f to Color.Transparent)))
      Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to shadeOf(0.35f), 0.24f to Color.Transparent, 0.52f to Color.Transparent, 1f to shadeOf(0.88f))))
    }
    // A layer of its own would have to be as large as the screen, for every frame of the change.
    SoftBackground(featured.picture(film), Modifier.graphicsLayer {
      alpha = far.value
      compositingStrategy = CompositingStrategy.ModulateAlpha
    })
  }
}
