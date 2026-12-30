package com.shelf.tv.play.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.shelf.tv.play.app
import com.shelf.tv.play.data.Folder
import com.shelf.tv.play.data.Progress
import com.shelf.tv.play.data.Series
import com.shelf.tv.play.data.Video

@Composable
fun VideoCard(video: Video, progress: Progress?, onClick: () -> Unit, modifier: Modifier = Modifier, source: String? = null) {
  val status = when {
    progress == null -> null
    progress.isWatched -> "Watched"
    progress.isResumable -> "${formatTime(progress.durationMs - progress.positionMs)} left"
    else -> null
  }
  MediaCard(video.title.name, listOfNotNull(source, status, video.details).joinToString(" · "), onClick, modifier) {
    val still = rememberStill(video)
    if (still != null) {
      Image(still.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else {
      Text(
        video.title.name,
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

@Composable
fun FolderCard(folder: Folder, onClick: () -> Unit, modifier: Modifier = Modifier, source: String? = null) {
  StackCard(folder.name, listOfNotNull(source, "Folder", videoCount(folder.videoCount)).joinToString(" · "), remember(folder) { folder.allVideos().first() }, onClick, modifier)
}

@Composable
fun SeriesCard(series: Series, onClick: () -> Unit, modifier: Modifier = Modifier) {
  StackCard(series.name, series.summary, series.episodes.first().video, onClick, modifier)
}

/** Stands for several videos: the still of one, with the sheet of a second card behind it. */
@Composable
private fun StackCard(title: String, details: String, cover: Video, onClick: () -> Unit, modifier: Modifier) {
  MediaCard(title, details, onClick, modifier) {
    val still = rememberStill(cover)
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
      modifier = Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = "$title, $details" },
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

@Composable
private fun rememberStill(video: Video): Bitmap? {
  val loader = LocalContext.current.app.thumbnails
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  var still by remember(video) { mutableStateOf(loader.cached(video)) }
  LaunchedEffect(video, lifecycle) {
    // Stops asking for stills while a video plays, so playback gets the whole network.
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      if (still == null) still = loader.load(video)
    }
  }
  return still
}
