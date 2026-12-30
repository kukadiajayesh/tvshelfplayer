package com.shelf.tv.play.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.shelf.tv.play.data.AllInOne
import com.shelf.tv.play.data.Progress
import com.shelf.tv.play.data.Video
import com.shelf.tv.play.movies.ArtSize
import com.shelf.tv.play.movies.MovieInfo
import com.shelf.tv.play.movies.Films

/** What a film is about, and for every copy there is of it a button and where the file is. */
@Composable
fun FilmScreen(film: Video, info: MovieInfo?, all: AllInOne, films: Films, progress: Map<String, Progress>, onVideo: (Video) -> Unit) {
  // The order stays while the page is open, so nothing moves under the viewer's thumb after playing one.
  val copies = remember(film, films) { films.copiesOf(film, progress) }
  val first = remember { FocusRequester() }
  LaunchedEffect(Unit) { first.requestFocus() }
  Box(Modifier.fillMaxSize()) {
    val backdrop = info?.backdrop?.let { rememberArt(it, ArtSize.SLIDE) } ?: if (info?.backdrop == null) rememberLargeStill(film) else null
    if (backdrop != null) Image(backdrop.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    val ink = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to ink, 0.45f to ink.copy(alpha = 0.92f), 1f to ink.copy(alpha = 0.35f))))
    Row(Modifier.fillMaxSize().padding(horizontal = EdgeH, vertical = EdgeV), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(32.dp)) {
      if (info != null) Poster(info, 200)
      // Scrolls for a film with more copies than fit.
      Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Text(info?.title ?: film.title.name, style = MaterialTheme.typography.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (info != null) InfoLine(listOfNotNull(info.year?.toString(), info.stars), Modifier.padding(top = 6.dp))
        if (!info?.description.isNullOrEmpty()) {
          Text(info.description, Modifier.padding(top = 14.dp, end = 80.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 5, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
          copies.forEachIndexed { index, copy ->
            val left = all.progress(copy, progress)?.takeIf { it.isResumable }?.let { formatTime(it.durationMs - it.positionMs) }
            val text = "${if (left != null) "Resume · $left left" else "Play"} · ${all.source(copy)} · ${copy.details}"
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              if (index == 0) Button(onClick = { onVideo(copy) }, Modifier.focusRequester(first)) { Text(text) }
              else OutlinedButton(onClick = { onVideo(copy) }) { Text(text) }
              listOfNotNull(copy, all.copyOf(copy)).forEach { file ->
                Text(
                  file.realPath ?: "Google Drive",
                  Modifier.padding(start = 4.dp),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 3,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun Poster(info: MovieInfo, width: Int) {
  val poster = info.poster?.let { rememberArt(it, ArtSize.POSTER) } ?: return
  Image(poster.asImageBitmap(), null, Modifier.size(width.dp, (width * 3 / 2).dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
}

@Composable
fun InfoLine(parts: List<String>, modifier: Modifier = Modifier) {
  Text(parts.joinToString(" · "), modifier, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}
