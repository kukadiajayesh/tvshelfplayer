package com.tv.shelf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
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

@Composable
fun HomeScreen(
  state: LibraryState,
  all: AllInOne,
  films: Films,
  progress: Map<String, Progress>,
  onFolder: (Folder) -> Unit,
  onSeries: (Series) -> Unit,
  onVideo: (Video) -> Unit,
  /** For a video that was picked from a list rather than to go on with. */
  onFilm: (Video) -> Unit,
  onSearch: () -> Unit,
  onRefresh: () -> Unit,
  onSettings: () -> Unit,
  onAddPc: () -> Unit,
  onDrive: () -> Unit,
) {
  if (state.drives.isEmpty()) {
    HomeMessage(state, onRefresh, onSettings, onAddPc, onDrive)
    return
  }
  val started = remember(films, progress) {
    all.videos.mapNotNull { v -> all.progress(v, progress)?.takeIf { it.isResumable }?.let { v to it } }
      .sortedByDescending { it.second.updatedAt }.map { it.first }.let(films::oneEach).take(15)
  }
  val layout = LocalLayout.current
  // On a small collection this would only repeat the list below it.
  val recent = remember(films) { if (all.videos.size > 10) films.oneEach(all.videos.sortedByDescending { it.modifiedMillis }).take(15) else emptyList() }
  // Folders first, then the films that are not in one.
  val rows = remember(films, layout.columns) { (all.folders + films.oneEach(all.looseVideos)).chunked(layout.columns) }
  val hasMovieInfo = LocalMovies.current.isNotEmpty()
  val featured = remember(films) { films.oneEach(all.featured) }
  val slider = remember(featured) { SliderState(featured) }
  val focus = rememberFocusMemory(
    "slider".takeIf { all.featured.isNotEmpty() } ?: started.firstOrNull()?.let { "continue|${it.id}" } ?: recent.firstOrNull()?.let { "recent|${it.id}" }
      ?: all.folders.firstOrNull()?.let { "all|${it.id}" } ?: all.looseVideos.firstOrNull()?.let { "all|${it.id}" }
  )

  @Composable
  fun Card(video: Video, key: String, modifier: Modifier) =
    FilmCard(video, all, films, progress, { onFilm(video) }, modifier.remembered(focus, key))

  val list = rememberLazyListState()
  // Turning a phone changes how many films fit in a row. The same films stay in view, not the same row number.
  val above = 2 + listOf(featured, started, recent, all.series).count { it.isNotEmpty() }
  var columns by rememberSaveable { mutableIntStateOf(layout.columns) }
  LaunchedEffect(layout.columns) {
    val row = list.firstVisibleItemIndex - above
    if (row > 0 && columns != layout.columns) list.scrollToItem(above + row * columns / layout.columns)
    columns = layout.columns
  }

  LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(vertical = EdgeV), verticalArrangement = Arrangement.spacedBy(20.dp)) {
    item(key = "header") { Header(state, onSearch, onRefresh, onSettings) }
    if (all.featured.isNotEmpty()) item(key = "slider") {
      MovieSlider(slider, { films.progress(it, progress) }, all::source, onFilm, Modifier.padding(horizontal = EdgeH).remembered(focus, "slider"))
    }
    listOf(Triple("continue", "Continue watching", started), Triple("recent", "Recently added", recent)).forEach { (key, title, videos) ->
      if (videos.isNotEmpty()) item(key = key) {
        Column {
          ShelfTitle(title)
          LazyRow(
            Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = EdgeH, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(layout.gap),
          ) {
            items(videos, key = { it.id }) {
              val id = "$key|${it.id}"
              // Goes on with exactly the copy that was started.
              if (key == "continue") VideoCard(it, all.progress(it, progress), { onVideo(it) }, Modifier.width(layout.cardWidth).remembered(focus, id), all.source(it))
              else Card(it, id, Modifier.width(layout.cardWidth))
            }
          }
        }
      }
    }
    if (all.series.isNotEmpty()) item(key = "series") {
      Column {
        ShelfTitle("Series", if (all.series.size == 1) "1 show" else "${all.series.size} shows")
        LazyRow(
          Modifier.focusRestorer(),
          contentPadding = PaddingValues(horizontal = EdgeH, vertical = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(layout.gap),
        ) {
          items(all.series, key = { it.id }) { SeriesCard(it, { onSeries(it) }, Modifier.width(layout.cardWidth).remembered(focus, it.id)) }
        }
      }
    }
    item(key = "all") {
      val count = all.folders.sumOf { it.videoCount } + all.looseVideos.size
      ShelfTitle("All movies", if (count == 0) "No videos here" else videoCount(count))
    }
    // On a TV the row number never changes for another reason than new films, and then the selected one should stay.
    itemsIndexed(rows, key = { index, row -> if (!layout.isTv) "row|$index" else row.first().let { if (it is Folder) it.id else (it as Video).id } }) { _, row ->
      Row(Modifier.padding(horizontal = EdgeH), horizontalArrangement = Arrangement.spacedBy(layout.gap)) {
        row.forEach {
          if (it is Folder) {
            FolderCard(it, { onFolder(it) }, Modifier.weight(1f).remembered(focus, "all|${it.id}"), all.source(it))
          } else if (it is Video) {
            Card(it, "all|${it.id}", Modifier.weight(1f))
          }
        }
        repeat(layout.columns - row.size) { Spacer(Modifier.weight(1f)) }
      }
    }
    // TMDB asks for this wherever its data is used.
    if (hasMovieInfo) item(key = "credits") {
      Text(
        "Descriptions, pictures and ratings: TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB.",
        Modifier.padding(horizontal = EdgeH),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun ShelfTitle(title: String, note: String? = null) {
  Row(Modifier.padding(horizontal = EdgeH), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(title, Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineSmall)
    if (note != null) Text(note, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun Header(state: LibraryState, onSearch: () -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit) {
  @Composable
  fun Title(modifier: Modifier) =
    Column(modifier) {
      Text("TvShelfPlayer", style = MaterialTheme.typography.headlineMedium)
      val (drive, onPcs) = state.drives.partition { it.downloads.isOnGoogleDrive }
      val pcs = onPcs.map { PcShare.pcId(it.share) }.toSet()
      val pcNames = if (state.pcs.size == 1) listOf("your PC").filter { pcs.isNotEmpty() } else state.pcs.filter { it.id in pcs }.map { it.label }
      val names = pcNames + listOf("Google Drive").filter { drive.isNotEmpty() }
      val sources = "Playing from " + if (names.size < 2) names.joinToString() else "${names.dropLast(1).joinToString()} and ${names.last()}"
      val problem = state.error ?: state.driveProblem ?: state.skipped.values.flatten().takeIf { it.isNotEmpty() }?.let { "Skipped: ${it.joinToString()}" }
      when {
        state.isScanning -> Scanning("Scanning ${if (state.pcs.size == 1) "your PC" else "your PCs"} for new videos…", Modifier.padding(top = 4.dp))
        // Without a connected Drive this is only a quick look whether there is one.
        state.isDriveLoading && drive.isNotEmpty() -> Scanning("Scanning Google Drive for new videos…", Modifier.padding(top = 4.dp))
        else -> Text(
          problem ?: sources,
          style = MaterialTheme.typography.bodyMedium,
          color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

  @Composable
  fun Buttons() {
    OutlinedButton(onClick = onSearch) { Text("Search") }
    OutlinedButton(onClick = onRefresh) { Text("Refresh") }
    OutlinedButton(onClick = onSettings) { Text("Settings") }
  }

  if (LocalLayout.current.isNarrow) {
    Column(Modifier.fillMaxWidth().padding(horizontal = EdgeH), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Title(Modifier)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Buttons() }
    }
  } else {
    Row(Modifier.fillMaxWidth().padding(horizontal = EdgeH), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Title(Modifier.weight(1f))
      Buttons()
    }
  }
}

@Composable
private fun Scanning(text: String, modifier: Modifier = Modifier) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    // TV Material has no progress indicator of its own.
    CircularProgressIndicator(Modifier.size(16.dp).clearAndSetSemantics {}, color = MaterialTheme.colorScheme.primary, strokeWidth = 2.dp)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
  }
}

/** Shown while there is nothing to browse: first scan, or the PC could not be read. */
@Composable
private fun HomeMessage(state: LibraryState, onRefresh: () -> Unit, onSettings: () -> Unit, onAddPc: () -> Unit, onDrive: () -> Unit) {
  Column(Modifier.fillMaxSize().padding(horizontal = EdgeH, vertical = EdgeV), verticalArrangement = Arrangement.Center) {
    if (state.pcs.isEmpty()) {
      Text("Where are your videos?", style = MaterialTheme.typography.headlineMedium)
      Text("Add a PC on this network, or Google Drive. You can add more later in Settings.", Modifier.padding(top = 8.dp, bottom = 24.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      val add = remember { FocusRequester() }
      FocusFirst(add)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onAddPc, Modifier.focusRequester(add)) { Text("Add a PC") }
        OutlinedButton(onClick = onDrive) { Text("Google Drive") }
      }
      return@Column
    }
    val error = state.error
    if (error == null || state.isScanning) {
      Text("Finding your videos", style = MaterialTheme.typography.headlineMedium)
      Scanning("Scanning ${state.pcs.joinToString { it.label }}. The first time can take a moment.", Modifier.padding(top = 10.dp, bottom = 24.dp))
      // Google Drive works without the PC, so do not make the viewer wait for it.
      val driveButton = remember { FocusRequester() }
      FocusFirst(driveButton)
      OutlinedButton(onClick = onDrive, Modifier.focusRequester(driveButton)) { Text("Google Drive") }
      return@Column
    }
    val retry = remember { FocusRequester() }
    FocusFirst(retry)
    Text("No videos to show", style = MaterialTheme.typography.headlineMedium)
    Text(error, Modifier.widthIn(max = 620.dp).padding(top = 8.dp, bottom = 24.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(onClick = onRefresh, Modifier.focusRequester(retry)) { Text("Try again") }
      OutlinedButton(onClick = onSettings) { Text("Settings") }
      OutlinedButton(onClick = onDrive) { Text("Google Drive") }
    }
  }
}

/** Remembers the focused card, so coming back to a screen lands where the viewer left it. */
class FocusMemory(val initial: String?, private val onFocused: (String) -> Unit) {
  var isPlaced = false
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
  return focusRequester(requester).onFocusChanged { if (it.hasFocus) memory.focused(key) }
}
