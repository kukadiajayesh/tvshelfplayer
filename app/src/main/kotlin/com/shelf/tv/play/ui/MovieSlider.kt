package com.shelf.tv.play.ui

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.shelf.tv.play.app
import com.shelf.tv.play.data.Progress
import com.shelf.tv.play.data.Video
import kotlinx.coroutines.delay

private const val MAX_SLIDES = 5
private const val SLIDE_MS = 7_000L

/** Which films the slider shows. Kept outside the list, so scrolling away and back changes nothing. */
class SliderState(private val films: List<Video>) {
  private val pictures = mutableStateMapOf<String, Bitmap>()
  private var currentId by mutableStateOf<String?>(null)

  /** Only films with a picture, because a slide is mostly picture. Until the first is ready, one without. */
  val slides: List<Video> get() = films.filter { it.id in pictures }.take(MAX_SLIDES).ifEmpty { films.take(1) }
  val index: Int get() = slides.indexOfFirst { it.id == currentId }.coerceAtLeast(0)

  fun picture(video: Video): Bitmap? = pictures[video.id]

  fun move(by: Int) {
    val slides = slides
    if (slides.isNotEmpty()) currentId = slides[(index + by).mod(slides.size)].id
  }

  suspend fun loadPictures(load: suspend (Video) -> Bitmap?) {
    for (film in films) {
      if (pictures.size >= MAX_SLIDES) return
      if (film.id !in pictures) load(film)?.let { pictures[film.id] = it }
    }
  }
}

/** The newest films, one at a time. Left and right change the film, OK plays it. */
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
  val thumbnails = LocalContext.current.app.thumbnails
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(state, lifecycle) {
    // Like the cards: nothing is fetched while a video plays.
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { state.loadPictures(thumbnails::loadLarge) }
  }
  LaunchedEffect(film.id, slides.size, lifecycle) {
    // Starts over after every change, so a film chosen with the remote stays its full time.
    if (slides.size > 1) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      delay(SLIDE_MS)
      state.move(1)
    }
  }

  val shape = RoundedCornerShape(14.dp)
  val panel = MaterialTheme.colorScheme.surfaceVariant
  val left = progress(film)?.takeIf { it.isResumable }?.let { formatTime(it.durationMs - it.positionMs) }
  val action = if (left != null) "Resume · $left left" else "Play"
  val details = "${source(film)} · ${film.details}"
  Card(
    onClick = { onVideo(film) },
    modifier = modifier.fillMaxWidth().height(230.dp)
      .onPreviewKeyEvent { event ->
        val step = when (event.key) {
          Key.DirectionLeft -> -1
          Key.DirectionRight -> 1
          else -> 0
        }
        if (step != 0 && event.type == KeyEventType.KeyDown) state.move(step)
        step != 0
      }
      .semantics { contentDescription = "${film.title.name}, $details, $action, film ${index + 1} of ${slides.size}" },
    shape = CardDefaults.shape(shape),
    colors = CardDefaults.colors(containerColor = panel),
    scale = CardDefaults.scale(focusedScale = 1.01f),
    border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), shape = shape)),
  ) {
    Box(Modifier.fillMaxSize().clearAndSetSemantics {}) {
      Crossfade(film, animationSpec = tween(600), label = "film") { shown ->
        Box(Modifier.fillMaxSize()) {
          Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.66f)) {
            state.picture(shown)?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to panel, 0.45f to Color.Transparent)))
          }
          Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.46f).padding(start = 28.dp)) {
            Text(shown.title.name, style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${source(shown)} · ${shown.details}", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
      Text(
        "▶  $action",
        Modifier.align(Alignment.BottomStart).padding(start = 28.dp, bottom = 22.dp)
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
