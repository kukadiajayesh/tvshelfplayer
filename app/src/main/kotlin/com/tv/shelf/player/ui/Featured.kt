package com.tv.shelf.player.ui

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.tv.shelf.player.app
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.ArtSize
import com.tv.shelf.player.movies.MovieInfo
import com.tv.shelf.player.movies.infoKey

private const val MAX_FILMS = 5

/** The newest films, shown large. Kept outside the list, so scrolling away and back changes nothing. */
class Featured(val all: List<Video>) {
  private val pictures = mutableStateMapOf<String, Bitmap>()
  /** The films whose picture came from TMDB, with its address there. */
  private val art = mutableMapOf<String, String>()
  private var currentId by mutableStateOf<String?>(null)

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
    SoftBackground(featured.picture(film), Modifier.graphicsLayer { alpha = far.value })
  }
}
