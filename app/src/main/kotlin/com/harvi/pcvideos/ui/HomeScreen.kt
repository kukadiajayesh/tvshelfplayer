package com.harvi.pcvideos.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.harvi.pcvideos.data.Folder
import com.harvi.pcvideos.data.LibraryState
import com.harvi.pcvideos.data.Progress
import com.harvi.pcvideos.data.Video

private class Shelf(val key: String, val title: String, val note: String?, val folders: List<Folder>, val videos: List<Video>)

@Composable
fun HomeScreen(
  state: LibraryState,
  progress: Map<String, Progress>,
  onFolder: (Folder) -> Unit,
  onVideo: (Video) -> Unit,
  onRefresh: () -> Unit,
  onConnection: () -> Unit,
) {
  if (state.drives.isEmpty()) {
    HomeMessage(state, onRefresh, onConnection)
    return
  }
  val shelves = remember(state.drives, progress) { shelves(state, progress) }
  val focus = rememberFocusMemory(shelves.firstOrNull { it.folders.isNotEmpty() || it.videos.isNotEmpty() }?.let { it.key + (it.folders.firstOrNull()?.id ?: it.videos.first().id) })

  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = EdgeV), verticalArrangement = Arrangement.spacedBy(20.dp)) {
    item(key = "header") { Header(state, onRefresh, onConnection) }
    items(shelves, key = { it.key }) { shelf ->
      Column {
        Row(Modifier.padding(horizontal = EdgeH), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(shelf.title, Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineSmall)
          if (shelf.note != null) Text(shelf.note, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (shelf.folders.isEmpty() && shelf.videos.isEmpty()) {
          Text("No videos in this Downloads folder yet.", Modifier.padding(horizontal = EdgeH, vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
          LazyRow(
            Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = EdgeH, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
          ) {
            items(shelf.folders, key = { it.id }) { FolderCard(it, { onFolder(it) }, Modifier.width(196.dp).remembered(focus, shelf.key + it.id)) }
            items(shelf.videos, key = { it.id }) { VideoCard(it, progress[it.id], { onVideo(it) }, Modifier.width(196.dp).remembered(focus, shelf.key + it.id)) }
          }
        }
      }
    }
  }
}

private fun shelves(state: LibraryState, progress: Map<String, Progress>): List<Shelf> = buildList {
  val started = state.videos.filter { progress[it.id]?.isResumable == true }.sortedByDescending { progress[it.id]!!.updatedAt }
  if (started.isNotEmpty()) add(Shelf("continue|", "Continue watching", null, emptyList(), started.take(15)))
  // On a small collection this would only repeat the shelves below it.
  if (state.videos.size > 10) add(Shelf("recent|", "Recently added", null, emptyList(), state.videos.sortedByDescending { it.modifiedMillis }.take(15)))
  state.drives.forEach { drive ->
    add(Shelf("drive|${drive.share}|", drive.label, "${drive.downloads.name}, ${videoCount(drive.downloads.videoCount)}", drive.downloads.folders, drive.downloads.videos))
  }
}

@Composable
private fun Header(state: LibraryState, onRefresh: () -> Unit, onConnection: () -> Unit) {
  Row(Modifier.fillMaxWidth().padding(horizontal = EdgeH), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f)) {
      Text("PC Videos", style = MaterialTheme.typography.headlineMedium)
      val problem = state.error ?: state.skipped.takeIf { it.isNotEmpty() }?.let { "Skipped: ${it.joinToString()}" }
      Text(
        if (state.isScanning) "Looking for new videos on ${state.config.host}…" else problem ?: "Connected to ${state.config.host}",
        style = MaterialTheme.typography.bodyMedium,
        color = if (problem != null && !state.isScanning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    OutlinedButton(onClick = onRefresh) { Text("Refresh") }
    OutlinedButton(onClick = onConnection) { Text("Connection") }
  }
}

/** Shown while there is nothing to browse: first scan, or the PC could not be read. */
@Composable
private fun HomeMessage(state: LibraryState, onRefresh: () -> Unit, onConnection: () -> Unit) {
  Column(Modifier.fillMaxSize().padding(horizontal = EdgeH, vertical = EdgeV), verticalArrangement = Arrangement.Center) {
    if (state.error == null) {
      Text("Looking for videos on ${state.config.host}…", style = MaterialTheme.typography.headlineMedium)
      return@Column
    }
    val retry = remember { FocusRequester() }
    LaunchedEffect(Unit) { retry.requestFocus() }
    Text("No videos to show", style = MaterialTheme.typography.headlineMedium)
    Text(state.error, Modifier.widthIn(max = 620.dp).padding(top = 8.dp, bottom = 24.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Button(onClick = onRefresh, Modifier.focusRequester(retry)) { Text("Try again") }
      OutlinedButton(onClick = onConnection) { Text("Connection") }
    }
  }
}

/** Remembers the focused card, so coming back to a screen lands where the viewer left it. */
class FocusMemory(val initial: String?, private val onFocused: (String) -> Unit) {
  var isPlaced = false
  fun focused(key: String) = onFocused(key)
}

@Composable
fun rememberFocusMemory(first: String?): FocusMemory {
  var last by rememberSaveable { mutableStateOf<String?>(null) }
  return remember { FocusMemory(last ?: first) { last = it } }
}

@Composable
fun Modifier.remembered(memory: FocusMemory, key: String): Modifier {
  val requester = remember { FocusRequester() }
  if (key == memory.initial && !memory.isPlaced) {
    LaunchedEffect(Unit) {
      memory.isPlaced = true
      requester.requestFocus()
    }
  }
  return focusRequester(requester).onFocusChanged { if (it.hasFocus) memory.focused(key) }
}
