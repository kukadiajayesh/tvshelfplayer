package com.tv.shelf.player.ui

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.ArtSize
import com.tv.shelf.player.movies.MovieInfo
import com.tv.shelf.player.movies.infoKey
import kotlin.math.abs
import kotlinx.coroutines.delay

private const val MAX_SLIDES = 5
private const val SLIDE_MS = 7_000L

/** Which films the slider shows. Kept outside the list, so scrolling away and back changes nothing. */
class SliderState(private val films: List<Video>) {
  private val pictures = mutableStateMapOf<String, Bitmap>()
  /** The films whose picture came from TMDB, with its address there. */
  private val art = mutableMapOf<String, String>()
  private var currentId by mutableStateOf<String?>(null)

  /** Only films with a picture, because a slide is mostly picture. Until the first is ready, one without. */
  val slides: List<Video> get() = films.filter { it.id in pictures }.take(MAX_SLIDES).ifEmpty { films.take(1) }
  val index: Int get() = slides.indexOfFirst { it.id == currentId }.coerceAtLeast(0)

  /** The addresses of TMDB's pictures for these films, as far as known. */
  fun backdrops(movies: Map<String, MovieInfo>): Map<String, String> =
    films.mapNotNull { film -> movies[film.infoKey]?.backdrop?.let { film.id to it } }.toMap()

  fun picture(video: Video): Bitmap? = pictures[video.id]

  fun move(by: Int) {
    val slides = slides
    if (slides.isNotEmpty()) currentId = slides[(index + by).mod(slides.size)].id
  }

  /** Fills the slides, and replaces a still once TMDB's picture is known. */
  suspend fun loadPictures(backdrop: (Video) -> String?, loadArt: suspend (String) -> Bitmap?, loadStill: suspend (Video) -> Bitmap?) {
    var filled = 0
    for (film in films) {
      if (filled >= MAX_SLIDES) return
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

/** Calls [onSwipe] with 1 for a swipe to the next one and -1 for one back. */
@Composable
private fun Modifier.swipeable(onSwipe: (Int) -> Unit): Modifier {
  val action by rememberUpdatedState(onSwipe)
  return pointerInput(Unit) {
    var distance = 0f
    detectHorizontalDragGestures(
      onDragStart = { distance = 0f },
      onDragEnd = { if (abs(distance) > 48.dp.toPx()) action(if (distance < 0) 1 else -1) },
    ) { change, amount ->
      change.consume()
      distance += amount
    }
  }
}

/** The newest films, one at a time. Left and right or a swipe change the film, OK or a tap opens it. */
@Composable
fun MovieSlider(
  state: SliderState,
  progress: (Video) -> Progress?,
  source: (Video) -> String,
  onVideo: (Video) -> Unit,
  modifier: Modifier = Modifier,
) {
  val slides = state.slides
  val index = state.index
  val film = slides.getOrNull(index) ?: return
  val app = LocalContext.current.app
  val movies = LocalMovies.current
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  // Not all movies: during the first lookup those change every second, and loading would never get far.
  val backdrops = state.backdrops(movies)
  LaunchedEffect(state, backdrops, lifecycle) {
    // Like the cards: nothing is fetched while a video plays.
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      state.loadPictures({ backdrops[it.id] }, { app.art.load(it, ArtSize.SLIDE) }, app.thumbnails::loadLarge)
    }
  }
  LaunchedEffect(film.id, slides.size, lifecycle) {
    // Starts over after every change, so a film chosen with the remote stays its full time.
    if (slides.size > 1) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      delay(SLIDE_MS)
      state.move(1)
    }
  }

  val isNarrow = LocalLayout.current.isNarrow
  val shape = RoundedCornerShape(14.dp)
  val panel = MaterialTheme.colorScheme.surfaceVariant
  val left = progress(film)?.takeIf { it.isResumable }?.let { formatTime(it.durationMs - it.positionMs) }
  val action = if (left != null) "Resume · $left left" else "Details"
  fun title(video: Video) = movies[video.infoKey]?.displayTitle ?: video.title.name
  fun details(video: Video) = listOfNotNull(movies[video.infoKey]?.stars, source(video), video.details).joinToString(" · ")
  val description = movies[film.infoKey]?.description.orEmpty()
  Card(
    onClick = { onVideo(film) },
    modifier = modifier.fillMaxWidth().height(if (isNarrow) 340.dp else 250.dp)
      .swipeable { state.move(it) }
      .onPreviewKeyEvent { event ->
        val step = when (event.key) {
          Key.DirectionLeft -> -1
          Key.DirectionRight -> 1
          else -> 0
        }
        if (step != 0 && event.type == KeyEventType.KeyDown) state.move(step)
        step != 0
      }
      .semantics { contentDescription = "${title(film)}, ${details(film)}, $action, film ${index + 1} of ${slides.size}. $description" },
    shape = CardDefaults.shape(shape),
    colors = CardDefaults.colors(containerColor = panel),
    scale = CardDefaults.scale(focusedScale = 1.01f),
    border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), shape = shape)),
  ) {
    Box(Modifier.fillMaxSize().clearAndSetSemantics {}) {
      Crossfade(film, animationSpec = tween(600), label = "film") { shown ->
        Box(Modifier.fillMaxSize()) {
          // The picture beside the text, or above it where there is no room beside.
          Box(if (isNarrow) Modifier.align(Alignment.TopCenter).fillMaxWidth().height(200.dp) else Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.66f)) {
            state.picture(shown)?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            Box(Modifier.fillMaxSize().background(
              if (isNarrow) Brush.verticalGradient(0.5f to Color.Transparent, 1f to panel)
              else Brush.horizontalGradient(0f to panel, 0.2f to panel.copy(alpha = 0.85f), 0.6f to Color.Transparent)
            ))
          }
          val hasDescription = movies[shown.infoKey]?.description?.isNotEmpty() == true
          Column(
            if (isNarrow) Modifier.fillMaxWidth().padding(start = 16.dp, top = 176.dp, end = 16.dp)
            else Modifier.align(if (hasDescription) Alignment.TopStart else Alignment.CenterStart).fillMaxWidth(0.5f)
              .padding(start = 28.dp, top = if (hasDescription) 24.dp else 0.dp, end = 12.dp)
          ) {
            Text(title(shown), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = if (isNarrow) 1 else 2, overflow = TextOverflow.Ellipsis)
            Text(details(shown), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            movies[shown.infoKey]?.description?.takeIf { it.isNotEmpty() }?.let {
              Text(it, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = if (isNarrow) 2 else 3, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
      Text(
        if (left != null) "▶  $action" else action,
        Modifier.align(Alignment.BottomStart).padding(start = if (isNarrow) 16.dp else 28.dp, bottom = if (isNarrow) 16.dp else 22.dp)
          .background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 16.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onPrimary,
      )
      if (slides.size > 1) {
        Row(
          Modifier.align(Alignment.BottomEnd).padding(16.dp).background(Color(0x99000000), CircleShape).padding(horizontal = 8.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          repeat(slides.size) { Box(Modifier.size(7.dp).background(if (it == index) MaterialTheme.colorScheme.primary else Color(0x80FFFFFF), CircleShape)) }
        }
      }
    }
  }
}
