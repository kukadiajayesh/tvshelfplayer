package com.tv.shelf.player.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.Films
import com.tv.shelf.player.movies.infoKey
import com.tv.shelf.player.movies.onlyFilm

/** How far somebody is, in words. Null when there is nothing to say. */
fun Progress.status(): String? = when {
  isWatched -> "Watched"
  isResumable -> "${formatMinutes(durationMs - positionMs)} left"
  else -> null
}

/** One video. [title] and [note] say something else than its name and size where that helps more. */
@Composable
fun VideoCard(video: Video, progress: Progress?, onClick: () -> Unit, modifier: Modifier = Modifier, title: String? = null, note: String? = null, corner: Dp = 12.dp) {
  val info = LocalMovies.current[video.infoKey]
  PictureCard(
    title ?: info?.displayTitle ?: video.title.name,
    note ?: progress?.status() ?: video.details,
    video, info?.backdrop, onClick, modifier, progress, corner = corner,
  )
}

/** An episode among other things. It has the name of its show, and says which one it is. */
@Composable
fun EpisodeCard(video: Video, show: Series, progress: Progress?, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val episode = show.episodes.first { it.video.id == video.id }
  VideoCard(video, progress, onClick, modifier, LocalMovies.current[show.infoKey]?.title ?: show.name, "S${episode.season} E${episode.number} · ${progress?.status() ?: video.details}")
}

/** Stands for all copies of a film. */
@Composable
fun FilmCard(video: Video, all: AllInOne, films: Films, progress: Map<String, Progress>, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val show = all.showOf(video)
  if (show != null) return EpisodeCard(video, show, all.progress(video, progress), onClick, modifier)
  val copies = remember(video, films) { films.copiesOf(video) }
  val current = films.progress(video, progress) ?: all.progress(video, progress)
  VideoCard(video, current, onClick, modifier, note = current?.status() ?: if (copies.size > 1) "${copies.size} copies" else null)
}

@Composable
fun FolderCard(folder: Folder, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val movies = LocalMovies.current
  val cover = remember(folder) { folder.allVideos().first() }
  // A folder with one film in it, in several copies or with extras, looks like that film.
  val film = remember(folder, movies) { folder.onlyFilm(movies) }
  PictureCard(film?.displayTitle ?: folder.name, videoCount(folder.videoCount), cover, if (film != null) film.backdrop else movies[cover.infoKey]?.backdrop, onClick, modifier, icon = Icons.Folder)
}

@Composable
fun SeriesCard(series: Series, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val info = LocalMovies.current[series.infoKey]
  PictureCard(info?.title ?: series.name, series.summary, series.episodes.first().video, info?.backdrop, onClick, modifier)
}

/** A picture that rises when it is selected, with its name below. */
@Composable
private fun PictureCard(
  title: String,
  note: String,
  video: Video,
  backdrop: String?,
  onClick: () -> Unit,
  modifier: Modifier,
  progress: Progress? = null,
  icon: ImageVector? = null,
  corner: Dp = 12.dp,
) {
  val events = remember { MutableInteractionSource() }
  val isFocused by events.collectIsFocusedAsState()
  val isPressed by events.collectIsPressedAsState()
  // Only read while drawing. Composing anew for every frame is too much for a slow TV.
  val scale = animateFloatAsState(if (isPressed) 0.97f else if (isFocused) 1.1f else 1f, if (isPressed) tween(90) else settling(), label = "scale")
  val light = animateFloatAsState(if (isFocused) 1f else 0f, tween(200), label = "light")
  val shape = RoundedCornerShape(corner)
  Column(modifier.zIndex(if (isFocused) 1f else 0f)) {
    Box(
      Modifier.fillMaxWidth().aspectRatio(16f / 9)
        .graphicsLayer {
          scaleX = scale.value
          scaleY = scale.value
          shadowElevation = 20.dp.toPx() * light.value
          this.shape = shape
          clip = true
        }
        .background(Panel.Button.solid)
        .clickable(events, indication = null, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = "$title, $note" }
    ) {
      Box(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        val picture = rememberPicture(video, backdrop)
        if (picture != null) {
          Image(
            remember(picture) { picture.asImageBitmap() }, null,
            Modifier.fillMaxSize().drawWithContent {
              drawContent()
              // Light that falls on it from the top left.
              if (light.value > 0f) drawRect(Brush.linearGradient(0f to Color.White.copy(alpha = 0.3f), 0.34f to Color.White.copy(alpha = 0.05f), 0.5f to Color.Transparent), alpha = light.value)
            },
            contentScale = ContentScale.Crop,
          )
        } else {
          Text(title, Modifier.align(Alignment.Center).padding(16.dp), style = Type.Card, color = Quiet, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (progress != null && progress.isResumable) ProgressLine(progress.fraction, Modifier.align(Alignment.BottomCenter))
      }
    }
    Column(Modifier.padding(top = 14.dp).clearAndSetSemantics {}) {
      // What does not fit passes by, but only where the viewer is.
      Text(title, if (isFocused) Modifier.basicMarquee() else Modifier, style = Type.Card, color = if (isFocused) Color.White else Color.White.copy(alpha = 0.84f), maxLines = 1, overflow = TextOverflow.Ellipsis)
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        val mark = if (progress?.isWatched == true) Icons.Check else icon
        if (mark != null) Icon(mark, null, Modifier.size(14.dp), tint = Quiet)
        Text(note, style = Type.Note, color = Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
  }
}

@Composable
private fun ProgressLine(fraction: Float, modifier: Modifier) {
  Box(modifier.fillMaxWidth().height(40.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)))), contentAlignment = Alignment.BottomCenter) {
    Box(Modifier.padding(horizontal = 12.dp, vertical = 11.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.36f))) {
      Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(Color.White, CircleShape))
    }
  }
}
