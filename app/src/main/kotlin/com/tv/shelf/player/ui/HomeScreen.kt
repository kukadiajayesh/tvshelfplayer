package com.tv.shelf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.isOnGoogleDrive
import com.tv.shelf.player.movies.Films

/** What can be done from Home. */
class HomeActions(
  val onFolder: (Folder) -> Unit,
  val onSeries: (Series) -> Unit,
  /** Goes on with exactly this copy. */
  val onVideo: (Video) -> Unit,
  /** For a video that was picked from a list rather than to go on with. */
  val onFilm: (Video) -> Unit,
  val onSearch: () -> Unit,
  val onRefresh: () -> Unit,
  val onSettings: () -> Unit,
  val onAddPc: () -> Unit,
  val onDrive: () -> Unit,
  val onTorrent: () -> Unit,
  val onPhotos: () -> Unit,
  val onFiles: () -> Unit,
)

/** What Home shows, on a screen of any shape. */
class HomeContent(val state: LibraryState, val all: AllInOne, val films: Films, val progress: Map<String, Progress>, val featured: Featured?, val started: List<Video>, val recent: List<Any>) {
  /** What was added last, from new to old: films, clips and whole series. */
  val recentIds = recent.map { if (it is Series) it.id else (it as Video).id }
  /** Folders first, then the films that are not in one. */
  val movies: List<Any> = all.folders + films.oneEach(all.looseVideos)
  /** What the list on Home consists of before the rows of movies, from top to bottom. */
  val parts = listOfNotNull("top", "continue".takeIf { started.isNotEmpty() }, "recent".takeIf { recent.isNotEmpty() }, "series".takeIf { all.series.isNotEmpty() }, "all")
  val movieCount = all.folders.sumOf { it.videoCount } + all.looseVideos.size

  /** The copy of a film to play: the one that was started, or else the best. */
  fun best(film: Video) = films.copiesOf(film, progress).first()
}

@Composable
fun HomeScreen(state: LibraryState, all: AllInOne, films: Films, progress: Map<String, Progress>, actions: HomeActions) {
  if (state.drives.isEmpty()) {
    HomeMessage(state, actions)
    return
  }
  val started = remember(films, progress) {
    all.videos.mapNotNull { v -> all.progress(v, progress)?.takeIf { it.isResumable }?.let { v to it } }
      .sortedByDescending { it.second.updatedAt }.map { it.first }.let(films::oneEach).take(15)
  }
  // On a small collection this would only repeat the list below it.
  val recent = remember(films) { if (all.videos.size > 10) films.newest(15) else emptyList() }
  val newest = remember(films) { films.oneEach(all.featured) }
  val ambience = LocalAmbience.current
  val featured = remember(newest) {
    if (newest.isEmpty()) null else ambience.featured?.takeIf { it.all == newest } ?: Featured(newest).also { ambience.featured = it }
  }
  if (featured != null) LoadPictures(featured)
  val content = remember(state, films, progress, featured, started, recent) { HomeContent(state, all, films, progress, featured, started, recent) }
  val screen = LocalLayout.current
  val layout = if (Look.isMaterial && !screen.isNarrow) screen.besideRail() else screen
  // One list for every shape of the screen, so that turning a phone keeps the place in it.
  val list = rememberLazyListState()
  // That also changes how many films fit in a row. The same films stay in view, not the same row number.
  var columns by rememberSaveable { mutableIntStateOf(layout.columns) }
  LaunchedEffect(layout.columns) {
    val row = list.firstVisibleItemIndex - content.parts.size
    if (row > 0 && columns != layout.columns) list.scrollToItem(content.parts.size + row * columns / layout.columns)
    columns = layout.columns
  }
  if (screen.isNarrow) NarrowHome(content, actions, list)
  else CompositionLocalProvider(LocalLayout provides layout) { WideHome(content, actions, list, screen.railWidth) }
}

/** Something to go on with: exactly this copy, not just any of the film. */
@Composable
fun StartedCard(video: Video, home: HomeContent, onClick: () -> Unit, modifier: Modifier) {
  val progress = home.all.progress(video, home.progress)
  val show = home.all.showOf(video)
  if (show != null) EpisodeCard(video, show, progress, onClick, modifier) else VideoCard(video, progress, onClick, modifier)
}

/** A film or a whole series that is new. */
@Composable
fun RecentCard(item: Any, home: HomeContent, actions: HomeActions, modifier: Modifier) {
  if (item is Series) SeriesCard(item, { actions.onSeries(item) }, modifier)
  else if (item is Video) FilmCard(item, home.all, home.films, home.progress, { actions.onFilm(item) }, modifier)
}

/** Where the videos come from, or what is wrong or going on there. [short] is for a button, which has no room for an explanation. */
class SourceNews(val text: String, val isProblem: Boolean, val isBusy: Boolean, val short: String = text)

val LibraryState.news: SourceNews get() {
  val (drive, onPcs) = drives.partition { it.downloads.isOnGoogleDrive }
  val found = onPcs.map { PcShare.pcId(it.share) }.toSet()
  val names = pcs.filter { it.id in found }.map { it.name.ifBlank { if (pcs.size == 1) "Your PC" else it.host } } + listOf("Google Drive").filter { drive.isNotEmpty() }
  val problem = error ?: driveProblem ?: skipped.values.flatten().takeIf { it.isNotEmpty() }?.let { "Skipped: ${it.joinToString()}" }
  return when {
    // Without a connected Drive that is only a quick look whether there is one.
    isScanning || isDriveLoading && drive.isNotEmpty() -> SourceNews("Looking for new videos…", isProblem = false, isBusy = true, "Looking…")
    problem != null -> SourceNews(problem, isProblem = true, isBusy = false, if (error != null) "Not connected" else if (driveProblem != null) "Google Drive" else "Drives skipped")
    else -> SourceNews(if (names.size < 2) names.joinToString() else "${names.dropLast(1).joinToString()} and ${names.last()}", isProblem = false, isBusy = false)
  }
}

/** Shown while there is nothing to browse: first scan, or the PC could not be read. */
@Composable
private fun HomeMessage(state: LibraryState, actions: HomeActions) {
  val error = state.error
  val first = remember { FocusRequester() }
  val isTv = LocalLayout.current.isTv
  AmbientBackground(shade = if (state.pcs.isEmpty()) 0.5f else 0.64f)
  Column(
    Modifier.fillMaxSize().padding(start = EdgeH, end = EdgeH, top = EdgeTop, bottom = EdgeBottom),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
  ) {
    when {
      state.pcs.isEmpty() -> {
        Words("Where are your videos?", "Add a PC on this network, or Google Drive. You can add more later in Settings.")
        val tiles: @Composable (Modifier) -> Unit = { size ->
          Tile(Icons.Pc, "Add a PC", actions.onAddPc, size.focusRequester(first), isMain = true)
          Tile(Icons.Cloud, "Google Drive", actions.onDrive, size)
        }
        if (LocalLayout.current.isNarrow) Column(Modifier.padding(top = 36.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { tiles(Modifier.fillMaxWidth().height(112.dp)) }
        else Row(Modifier.padding(top = if (LocalLayout.current.isLow) 20.dp else 40.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) { tiles(Modifier.size(260.dp, if (LocalLayout.current.isLow) 112.dp else 148.dp)) }
      }
      error == null || state.isScanning -> {
        Waiting()
        Words("Finding your videos", "Looking on ${state.pcs.joinToString { it.label }}. The first time can take a moment. Google Drive works without waiting for it.", Modifier.padding(top = 30.dp))
        PillButton("Add Google Drive", actions.onDrive, Modifier.padding(top = 34.dp).focusRequester(first))
      }
      else -> {
        Words("No videos to show", error)
        val buttons: @Composable () -> Unit = {
          PillButton("Try again", actions.onRefresh, Modifier.focusRequester(first), isMain = true)
          PillButton("Settings", actions.onSettings)
          PillButton("Google Drive", actions.onDrive)
        }
        if (LocalLayout.current.isNarrow) Column(Modifier.padding(top = 32.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) { buttons() }
        else Row(Modifier.padding(top = 36.dp), Arrangement.spacedBy(18.dp)) { buttons() }
      }
    }
  }
  // Again whenever other buttons take the place of the selected one.
  val kind = if (state.pcs.isEmpty()) 0 else if (error == null || state.isScanning) 1 else 2
  if (isTv) LaunchedEffect(kind) { first.requestFocus() } else FocusFirst(first)
}

@Composable
private fun Words(title: String, text: String, modifier: Modifier = Modifier) {
  Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Text(title, style = Type.fitting(title, if (LocalLayout.current.isNarrow) Type.Title else Type.Hero), textAlign = TextAlign.Center)
    Text(text, Modifier.padding(top = 14.dp).widthIn(max = 560.dp), style = Type.balanced(Type.Lead), textAlign = TextAlign.Center)
  }
}

@Composable
private fun Tile(icon: ImageVector, text: String, onClick: () -> Unit, modifier: Modifier, isMain: Boolean = false) {
  Pressable(onClick, modifier, RoundedCornerShape(28.dp), Panel.Card, isMain = isMain) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Icon(icon, null, Modifier.size(42.dp))
      Text(text, style = Type.Section)
    }
  }
}

/** Remembers the focused card, so coming back to a screen lands where the viewer left it. */
class FocusMemory(val initial: String?, private val onFocused: (String) -> Unit) {
  var isPlaced = false
  /** Leads back to the card that had the selection last. */
  var last: FocusRequester? = null
  fun focused(key: String) = onFocused(key)
}

@Composable
fun rememberFocusMemory(first: String?, exists: (String) -> Boolean = { true }): FocusMemory {
  var last by rememberSaveable { mutableStateOf<String?>(null) }
  return remember { FocusMemory(last?.takeIf(exists) ?: first) { last = it } }
}

@Composable
fun Modifier.remembered(memory: FocusMemory, key: String, always: Boolean = false): Modifier {
  val requester = remember { FocusRequester() }
  val needsFocus = rememberNeedsFocus()
  if (key == memory.initial && !memory.isPlaced) {
    LaunchedEffect(Unit) {
      memory.isPlaced = true
      if (always || needsFocus()) requester.requestFocus()
    }
  }
  return focusRequester(requester).onFocusChanged {
    if (!it.hasFocus) return@onFocusChanged
    memory.last = requester
    memory.focused(key)
  }
}
