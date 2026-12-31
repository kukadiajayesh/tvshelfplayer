package com.tv.shelf.player.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.infoKey

private class Section(val title: String, val videos: List<Video>)

/** Every season of a show on one page, starting at the episode to watch next. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SeriesScreen(series: Series, all: AllInOne, progress: Map<String, Progress>, onVideo: (Video) -> Unit) {
  val sections = remember(series) {
    series.seasons.map { (number, episodes) -> Section(if (number == 0) "Specials" else "Season $number", episodes.map { it.video }) } +
      listOfNotNull(Section("Extras", series.extras).takeIf { it.videos.isNotEmpty() })
  }
  val first = remember { series.next { all.progress(it, progress) } }
  val focus = rememberFocusMemory(first.id)
  // The grid only makes what is on screen, so the episode has to be there before it can take the focus.
  val columns = LocalLayout.current.columns
  val position = remember {
    var index = 1
    for (section in sections) {
      val at = section.videos.indexOfFirst { it.id == first.id }
      if (at >= 0) return@remember if (section === sections.first() && at < columns) 0 else index + 1 + at
      index += 1 + section.videos.size
    }
    0
  }
  val density = LocalDensity.current
  val scrolling = remember(density) { with(density) { KeepInLowerHalf(below = 64.dp.toPx()) } }
  CompositionLocalProvider(LocalBringIntoViewSpec provides scrolling) { LazyVerticalGrid(
    GridCells.Fixed(LocalLayout.current.columns),
    Modifier.fillMaxSize(),
    state = rememberLazyGridState(position),
    contentPadding = PaddingValues(horizontal = EdgeH, vertical = EdgeV),
    horizontalArrangement = Arrangement.spacedBy(LocalLayout.current.gap),
    verticalArrangement = Arrangement.spacedBy(24.dp),
  ) {
    item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
      val info = LocalMovies.current[series.infoKey]
      Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        if (info != null) Poster(info, 100)
        Column {
          Text(info?.title ?: series.name, style = MaterialTheme.typography.headlineMedium)
          Text(series.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          if (info != null) {
            InfoLine(listOfNotNull(info.year?.toString(), info.stars), Modifier.padding(top = 4.dp))
            Text(info.description, Modifier.padding(top = 8.dp, end = if (LocalLayout.current.isNarrow) 0.dp else 80.dp), style = MaterialTheme.typography.bodyMedium, maxLines = if (LocalLayout.current.isNarrow) 8 else 4, overflow = TextOverflow.Ellipsis)
          }
        }
      }
    }
    sections.forEach { section ->
      item(key = section.title, span = { GridItemSpan(maxLineSpan) }) {
        Text(section.title, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleLarge)
      }
      items(section.videos, key = { it.id }) {
        VideoCard(it, all.progress(it, progress), { onVideo(it) }, Modifier.remembered(focus, it.id), all.source(it))
      }
    }
  } }
}

/**
 * TVs normally pull the focused card up to a third of the screen, which would push the show's name out of it.
 * This leaves a card in the lower half where it is, and puts any other in the middle. From the first row that is
 * far enough down for everything above it, so the page starts, and ends up again, at its very top.
 * [below] keeps the text under the card in view.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class KeepInLowerHalf(private val below: Float) : BringIntoViewSpec {
  override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
    val middle = containerSize / 2
    return if (offset >= middle && offset + size + below <= containerSize) 0f else offset - middle
  }
}

val Series.summary: String
  get() {
    val count = seasons.keys.count { it > 0 }
    return listOfNotNull(
      if (count == 1) "Season ${seasons.keys.first { it > 0 }}" else "$count seasons".takeIf { count > 0 },
      if (episodeCount == 1) "1 episode" else "$episodeCount episodes",
    ).joinToString(" · ")
  }
