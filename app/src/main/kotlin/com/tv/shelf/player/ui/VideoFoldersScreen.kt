package com.tv.shelf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcPlace

/**
 * Where to look for videos on a PC. [foldersIn] lists the folders in one place of it, or its drives.
 * [onDone] gets what was chosen, however the viewer leaves; nothing at all stands for everywhere.
 */
@Composable
fun VideoFoldersScreen(pc: PcConfig, foldersIn: suspend (place: String?) -> Result<List<String>>, onDone: (List<String>) -> Unit) {
  var chosen by rememberSaveable { mutableStateOf(pc.places) }
  var isBrowsing by rememberSaveable { mutableStateOf(false) }
  /** The open folder while [isBrowsing], or null for the list of drives. */
  var at by rememberSaveable { mutableStateOf<String?>(null) }
  fun up() {
    val now = at
    if (!isBrowsing) onDone(chosen)
    else if (now == null) isBrowsing = false
    else at = now.substringBeforeLast('\\', "").ifEmpty { null }
  }
  BackHandler(onBack = ::up)
  CompositionLocalProvider(LocalBack provides ::up) {
    AmbientBackground()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
      key(isBrowsing, at) {
        if (isBrowsing) Browse(at, foldersIn, onOpen = { at = it }) {
          chosen = PcPlace.add(chosen, it)
          isBrowsing = false
          at = null
        } else Chosen(pc, chosen, onRemove = { chosen = chosen - it }, onAdd = { isBrowsing = true }, onDone = { onDone(chosen) })
      }
      if (LocalLayout.current.isNarrow) BackButton(Modifier.align(Alignment.TopStart))
    }
  }
}

@Composable
private fun Chosen(pc: PcConfig, chosen: List<String>, onRemove: (String) -> Unit, onAdd: () -> Unit, onDone: () -> Unit) {
  val first = remember { FocusRequester() }
  // Again when the selected folder was removed.
  key(chosen) { FocusFirst(first) }
  Rows {
    item { Title("Video folders", if (chosen.isEmpty()) "The app looks for videos on all drives of ${pc.label}. That can take a while, so you can choose folders instead." else "The app looks for videos on ${pc.label} only in here, and in all folders inside.") }
    item {
      Row(Modifier.padding(bottom = 22.dp), Arrangement.spacedBy(16.dp)) {
        PillButton(if (chosen.isEmpty()) "Choose a folder" else "Add another", onAdd, Modifier.then(if (chosen.isEmpty()) Modifier.focusRequester(first) else Modifier), Icons.Plus, height = 50.dp)
        PillButton("Done", onDone, Modifier.then(if (chosen.isEmpty()) Modifier else Modifier.focusRequester(first)), isMain = true, height = 50.dp)
      }
    }
    itemsIndexed(chosen, key = { _, it -> it }) { index, place ->
      PlaceRow(Icons.Folder, PcPlace.label(place), Icons.Trash, index, chosen.size, label = "Remove ${PcPlace.label(place)}") { onRemove(place) }
    }
  }
}

@Composable
private fun Browse(at: String?, foldersIn: suspend (String?) -> Result<List<String>>, onOpen: (String) -> Unit, onChoose: (String) -> Unit) {
  val folders by produceState<Result<List<String>>?>(null) { value = foldersIn(at) }
  val first = remember { FocusRequester() }
  // Of the drives there is nothing to select before they are known.
  if (at != null || folders?.getOrNull()?.isNotEmpty() == true) FocusFirst(first)
  Rows {
    item {
      Title(at?.let(PcPlace::label) ?: "Drives", if (at == null) "Open the drive your videos are on." else "Choose this one, or open a folder in it.")
      if (at != null) PillButton(if (PcPlace.path(at).isEmpty()) "Choose the whole drive" else "Choose this folder", { onChoose(at) }, Modifier.padding(bottom = 22.dp).focusRequester(first), Icons.Check, isMain = true, height = 50.dp)
    }
    val found = folders?.getOrNull()
    when {
      folders == null -> item { Waiting(Modifier.padding(top = 8.dp), dot = 8.dp) }
      found == null -> item { Text(folders?.exceptionOrNull()?.message.orEmpty(), style = Type.Body, color = Alarm) }
      found.isEmpty() -> item { Text(if (at == null) "It is not sharing any drives with this account." else "There are no folders in it.", style = Type.Body, color = Quiet) }
      else -> itemsIndexed(found, key = { _, it -> it }) { index, place ->
        PlaceRow(
          if (at == null) Icons.Drive else Icons.Folder, if (at == null) PcPlace.label(place) else place.substringAfterLast('\\'), Icons.Forward, index, found.size,
          if (at == null && index == 0) Modifier.focusRequester(first) else Modifier,
        ) { onOpen(place) }
      }
    }
  }
}

@Composable
private fun Rows(content: LazyListScope.() -> Unit) = LazyColumn(
  Modifier.widthIn(max = 760.dp).fillMaxSize(),
  contentPadding = PaddingValues(start = EdgeH, end = EdgeH, top = EdgeTop + if (LocalLayout.current.isNarrow) 64.dp else 0.dp, bottom = EdgeBottom),
  verticalArrangement = Arrangement.spacedBy(4.dp), content = content,
)

@Composable
private fun Title(title: String, text: String) = Column(Modifier.padding(bottom = 20.dp)) {
  Text(title, style = Type.fitting(title, Type.Page), maxLines = 2, overflow = TextOverflow.Ellipsis)
  Text(text, Modifier.padding(top = 4.dp), style = Type.Body, color = Quiet)
}

@Composable
private fun PlaceRow(icon: ImageVector, name: String, action: ImageVector, index: Int, count: Int, modifier: Modifier = Modifier, label: String? = null, onClick: () -> Unit) {
  Pressable(onClick, modifier.fillMaxWidth().heightIn(min = 58.dp), rowShape(index, count), rest = Panel.List, lift = 1.03f, label = label) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
      Icon(icon, null, Modifier.size(24.dp))
      Text(name, Modifier.weight(1f), style = Type.Row, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Icon(action, null, Modifier.size(18.dp))
    }
  }
}
