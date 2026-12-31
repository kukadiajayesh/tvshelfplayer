package com.tv.shelf.player.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.ArtSize
import com.tv.shelf.player.movies.Films
import com.tv.shelf.player.movies.MovieInfo
import com.tv.shelf.player.movies.infoKey
import com.tv.shelf.player.movies.onlyFilm

@Composable
fun VideoCard(video: Video, progress: Progress?, onClick: () -> Unit, modifier: Modifier = Modifier, source: String? = null, details: String = video.details) {
  val status = when {
    progress == null -> null
    progress.isWatched -> "Watched"
    progress.isResumable -> "${formatTime(progress.durationMs - progress.positionMs)} left"
    else -> null
  }
  val info = LocalMovies.current[video.infoKey]
  val title = info?.displayTitle ?: video.title.name
  MediaCard(title, listOfNotNull(info?.stars, source, status, details).joinToString(" · "), onClick, modifier) {
    val still = rememberPicture(video, info?.backdrop)
    if (still != null) {
      Image(still.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else {
      Text(
        title,
        Modifier.align(Alignment.Center).padding(16.dp),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (progress != null && progress.isResumable) {
      Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(5.dp).background(Color(0xB3000000))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.fraction).background(MaterialTheme.colorScheme.primary))
      }
    }
  }
}

/** Stands for all copies of a film. */
@Composable
fun FilmCard(video: Video, all: AllInOne, films: Films, progress: Map<String, Progress>, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val copies = remember(video, films) { films.copiesOf(video) }
  if (copies.size == 1) return VideoCard(video, all.progress(video, progress), onClick, modifier, all.source(video))
  val qualities = copies.mapNotNull { it.title.quality }.distinct().joinToString(" + ").ifEmpty { null }
  VideoCard(
    video, films.progress(video, progress), onClick, modifier,
    source = copies.map(all::source).distinct().joinToString(" + "),
    details = listOfNotNull(qualities, "${copies.size} copies").joinToString(" · "),
  )
}

@Composable
fun FolderCard(folder: Folder, onClick: () -> Unit, modifier: Modifier = Modifier, source: String? = null) {
  val movies = LocalMovies.current
  val cover = remember(folder) { folder.allVideos().first() }
  // A folder with one film in it, in several copies or with extras, looks like that film.
  val film = remember(folder, movies) { folder.onlyFilm(movies) }
  StackCard(
    film?.displayTitle ?: folder.name,
    listOfNotNull(film?.stars, source, "Folder", videoCount(folder.videoCount)).joinToString(" · "),
    cover,
    onClick,
    modifier,
    if (film != null) film.backdrop else movies[cover.infoKey]?.backdrop,
  )
}

@Composable
fun SeriesCard(series: Series, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val info = LocalMovies.current[series.infoKey]
  StackCard(info?.title ?: series.name, listOfNotNull(info?.stars, series.summary).joinToString(" · "), series.episodes.first().video, onClick, modifier, info?.backdrop)
}

/** Stands for several videos: the still of one, with the sheet of a second card behind it. */
@Composable
private fun StackCard(title: String, details: String, cover: Video, onClick: () -> Unit, modifier: Modifier, backdrop: String? = null) {
  MediaCard(title, details, onClick, modifier) {
    val still = rememberPicture(cover, backdrop)
    val sheet = RoundedCornerShape(6.dp)
    Box(Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 10.dp).background(Color(0xFF4A565E), sheet))
    Box(Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 18.dp).background(Color(0xFF35414A), sheet)) {
      if (still != null) {
        Image(still.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
      }
    }
  }
}

@Composable
private fun MediaCard(
  title: String,
  details: String,
  onClick: () -> Unit,
  modifier: Modifier,
  picture: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
  val shape = RoundedCornerShape(10.dp)
  Column(modifier) {
    Card(
      onClick = onClick,
      modifier = Modifier.fillMaxWidth().then(if (LocalLayout.current.isTv) Modifier.height(110.dp) else Modifier.aspectRatio(16f / 9)).semantics { contentDescription = "$title, $details" },
      shape = CardDefaults.shape(shape),
      colors = CardDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
      scale = CardDefaults.scale(focusedScale = 1.06f),
      border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), shape = shape)),
    ) {
      Box(Modifier.fillMaxSize().clearAndSetSemantics {}, content = picture)
    }
    Column(Modifier.padding(top = 10.dp).clearAndSetSemantics {}) {
      Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

/** By [com.tv.shelf.player.movies.infoKey]. */
val LocalMovies = compositionLocalOf<Map<String, MovieInfo>> { emptyMap() }

/** TMDB's picture if there is one, otherwise a still from the video. */
@Composable
private fun rememberPicture(video: Video, backdrop: String?): Bitmap? {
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

/** A still from the video in the size of the screen. */
@Composable
fun rememberLargeStill(video: Video): Bitmap? {
  val thumbnails = LocalContext.current.app.thumbnails
  var still by remember(video) { mutableStateOf(thumbnails.cached(video)) }
  LaunchedEffect(video) { thumbnails.loadLarge(video)?.let { still = it } }
  return still
}

@Composable
fun rememberArt(path: String, size: ArtSize): Bitmap? {
  val art = LocalContext.current.app.art
  var picture by remember(path, size) { mutableStateOf(art.cached(path, size)) }
  LaunchedEffect(path, size) { if (picture == null) picture = art.load(path, size) }
  return picture
}
