package com.tv.shelf.player.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.episodeName
import com.tv.shelf.player.movies.infoKey

/** One season, or what else belongs to the show. [titles] go with [videos]. */
private class Section(val name: String, val videos: List<Video>, val titles: List<String>)

private val Series.sections: List<Section>
  get() = seasons.map { (number, episodes) -> Section(if (number == 0) "Specials" else "Season $number", episodes.map { it.video }, episodes.map { "${it.number}. ${it.video.episodeName ?: "Episode ${it.number}"}" }) } +
    listOfNotNull(Section("Extras", extras, extras.map { it.title.name }).takeIf { it.videos.isNotEmpty() })

/** A show, one season at a time, starting at the episode to watch next. [onPlayWith] is missing if there is no other player. */
@Composable
fun SeriesScreen(series: Series, all: AllInOne, progress: Map<String, Progress>, onVideo: (Video) -> Unit, onPlayWith: ((Video) -> Unit)?) {
  val sections = remember(series) { series.sections }
  val next = remember { series.next { all.progress(it, progress) } }
  var season by rememberSaveable { mutableIntStateOf(sections.indexOfFirst { s -> s.videos.any { it.id == next.id } }.coerceAtLeast(0)) }
  val info = LocalMovies.current[series.infoKey]
  val picture = rememberBackdrop(next, info?.backdrop)
  val ambience = LocalAmbience.current
  LaunchedEffect(picture) { if (picture != null) ambience.picture = picture }
  val shown = season.coerceAtMost(sections.lastIndex)
  val focus = rememberFocusMemory(next.id)
  /** The episode whose menu is open, or was, while that goes away. */
  var held by remember { mutableStateOf<Held?>(null) }
  var isHeldOpen by remember { mutableStateOf(false) }
  val delete = LocalDelete.current

  @Composable
  fun Seasons(modifier: Modifier) {
    // A choice of one would only be in the way.
    if (sections.size > 1) Segments(sections.map { it.name }, shown, { season = it }, modifier)
    else Text(sections.first().name, modifier, style = Type.Section)
  }

  @Composable
  fun Facts(modifier: Modifier, isWide: Boolean) = Column(modifier) {
    About(info?.title ?: series.name, listOfNotNull(info?.year?.toString(), series.summary), info, isWide = isWide)
    // Holding is nothing anybody would try by themselves.
    if (onPlayWith != null || sections[shown].videos.any { it.isDeletable }) Text(if (LocalLayout.current.isTv) "Hold OK on an episode for more" else "Hold an episode for more", Modifier.padding(top = 10.dp), style = Type.Note, color = Quiet)
  }

  @Composable
  fun Card(index: Int, modifier: Modifier) {
    val video = sections[shown].videos[index]
    val at = all.progress(video, progress)
    // The size tells two files of the same episode apart.
    val title = sections[shown].titles[index]
    val opener = remember { FocusRequester() }
    var place by remember { mutableStateOf(Rect.Zero) }
    val onHold = {
      held = Held(video, "${info?.title ?: series.name}, ${sections[shown].name}: $title", title, place, opener)
      isHeldOpen = true
    }
    VideoCard(
      video, at, { onVideo(video) }, modifier.focusRequester(opener).onGloballyPositioned { place = it.boundsInRoot() }, title, listOfNotNull(at?.status(), video.details).joinToString(" · "), corner = 13.dp,
      onHold = onHold.takeIf { onPlayWith != null || video.isDeletable },
    )
  }

  @Composable
  fun More() {
    val it = held ?: return
    fun then(action: () -> Unit) {
      isHeldOpen = false
      action()
    }
    Menu(
      isHeldOpen, it.place, it.title,
      listOfNotNull(
        onPlayWith?.let { play -> Choice("Play with…") { then { play(it.video) } } },
        Choice("Delete…") { then { delete(ToDelete(it.name, it.video)) } }.takeIf { _ -> it.video.isDeletable },
      ),
      onClose = { isHeldOpen = false }, it.opener, panel = Panel.OverFilm,
    )
  }

  if (LocalLayout.current.isNarrow) {
    val height = (LocalLayout.current.height * 0.4f).coerceIn(240.dp, 420.dp)
    val list = rememberLazyListState()
    val isScrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Layered(behind = {
      LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = EdgeBottom), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item(key = "about") {
          Box {
            Box(Modifier.fillMaxWidth().height(height)) {
              if (picture != null) FullPicture(remember(picture) { picture.asImageBitmap() })
              Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Night.copy(alpha = 0.25f), 0.35f to Color.Transparent, 0.8f to Night.copy(alpha = 0.7f), 1f to Night)))
            }
            Facts(Modifier.padding(start = EdgeH, end = EdgeH, top = height - 90.dp), isWide = false)
          }
        }
        item(key = "seasons") { Seasons(Modifier.padding(horizontal = EdgeH)) }
        val rows = sections[shown].videos.indices.chunked(2)
        items(rows, key = { sections[shown].videos[it.first()].id }) { row ->
          Row(Modifier.padding(horizontal = EdgeH), Arrangement.spacedBy(LocalLayout.current.gap)) {
            row.forEach { Card(it, Modifier.weight(1f)) }
            if (row.size == 1) Spacer(Modifier.weight(1f))
          }
        }
      }
    }, Modifier.fillMaxSize()) {
      TopEdge(isScrolled)
      BackButton(Modifier.align(Alignment.TopStart))
    }
    More()
    return
  }

  Layered(behind = {
    if (Look.isMaterial) return@Layered CornerPicture(remember(picture) { picture?.asImageBitmap() }, bottom = if (LocalLayout.current.isLow) 0.38f else 0.46f)
    if (picture != null) FullPicture(remember(picture) { picture.asImageBitmap() })
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to shadeOf(0.9f), 0.4f to shadeOf(0.78f), 0.58f to shadeOf(0.44f), 0.82f to Color.Transparent)))
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.34f to Color.Transparent, 0.88f to shadeOf(0.9f))))
  }, Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(top = EdgeTop, bottom = EdgeBottom)) {
      Box(Modifier.weight(1f).padding(horizontal = EdgeH), contentAlignment = Alignment.CenterStart) {
        // Lying on its side a phone has no room for more than the name.
        if (LocalLayout.current.isLow) Text(info?.title ?: series.name, style = Type.Title, maxLines = 1) else Facts(Modifier.widthIn(max = if (Look.isMaterial) besidePicture else 520.dp), isWide = true)
      }
      Seasons(Modifier.padding(horizontal = EdgeH))
      key(shown) { Episodes(sections[shown].videos, next.id, focus) { index, modifier -> Card(index, modifier) } }
    }
  }
  More()
}

private class Held(val video: Video, val name: String, val title: String, val place: Rect, val opener: FocusRequester)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Episodes(videos: List<Video>, nextId: String, focus: FocusMemory, card: @Composable (Int, Modifier) -> Unit) {
  val layout = LocalLayout.current
  val density = LocalDensity.current
  val width = 232.dp
  // The one before the next stays in view, to show where the viewer is. Where they were last time counts for more.
  val start = videos.indexOfFirst { it.id == (focus.initial ?: nextId) }.takeIf { it >= 0 } ?: videos.indexOfFirst { it.id == nextId }.coerceAtLeast(0)
  val list = rememberLazyListState((start - 1).coerceAtLeast(0))
  val entry = remember { FocusRequester() }
  val spec = remember(density, layout) { with(density) { RestAt((layout.edgeH + width + layout.gap).toPx()) } }
  CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
    LazyRow(
      Modifier.keepsSideways().focusRestorer(entry), list,
      contentPadding = PaddingValues(start = EdgeH, end = EdgeH, top = 22.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(layout.gap),
    ) {
      itemsIndexed(videos, key = { _, it -> it.id }) { index, video ->
        card(index, Modifier.width(width).then(if (index == start) Modifier.focusRequester(entry) else Modifier).remembered(focus, video.id))
      }
    }
  }
}

val Series.summary: String
  get() {
    val count = seasons.keys.count { it > 0 }
    return listOfNotNull(
      if (count == 1) "Season ${seasons.keys.first { it > 0 }}" else "$count seasons".takeIf { count > 0 },
      if (episodeCount == 1) "1 episode" else "$episodeCount episodes",
    ).joinToString(", ")
  }
