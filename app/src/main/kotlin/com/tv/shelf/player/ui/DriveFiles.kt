package com.tv.shelf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.files.Kind
import com.tv.shelf.player.gdrive.DriveFile
import com.tv.shelf.player.gdrive.DriveTree
import com.tv.shelf.player.photos.Album
import com.tv.shelf.player.photos.Photo
import com.tv.shelf.player.torrent.TorrentSource
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One folder of Google Drive, [id], asked for just now. Nothing in it can be changed from here. */
@Composable
fun DriveFolderScreen(id: String, name: String, onFolder: (DriveFile) -> Unit, onPlay: (Video) -> Unit) {
  val app = LocalContext.current.app
  val drive = app.drive
  val layout = LocalLayout.current
  val scope = rememberCoroutineScope()
  /** Null until Google has answered. */
  var files by remember { mutableStateOf(drive.known(id)) }
  var trouble by remember { mutableStateOf<String?>(null) }
  var tries by remember { mutableIntStateOf(0) }
  LaunchedEffect(tries) {
    trouble = null
    drive.list(id).fold({ files = it }, { trouble = it.message })
  }
  /** About the file that was pressed last. */
  var note by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(note) {
    if (note == null) return@LaunchedEffect
    delay(6_000)
    note = null
  }
  val shown = files.orEmpty()
  var photoAt by rememberSaveable { mutableStateOf<String?>(null) }
  val photos = remember(shown) { shown.filter { it.kind == Kind.Photo } }
  val photo = photos.indexOfFirst { it.id == photoAt }
  val focus = rememberFocusMemory(null)
  if (photo >= 0) {
    BackHandler { photoAt = null }
    PhotoViewer(
      remember(photos) { Album(DriveTree.SHARE, id, name, photos.map { Photo(DriveTree.SHARE, DriveTree.path(it), it.sizeBytes, it.modifiedMillis, it.name) }) }, photo,
      onShown = { index -> photos.getOrNull(index)?.let { photoAt = it.id; focus.focused(it.id) } }, onClose = { photoAt = null },
    )
    return
  }

  fun open(file: DriveFile) {
    when (file.kind) {
      Kind.Folder -> onFolder(file)
      Kind.Video, Kind.Sound -> {
        // The player goes on with the others after it.
        val all = if (file.kind == Kind.Video) DriveTree.videosIn(shown) else DriveTree.soundsIn(shown)
        app.explorer.offer(all)
        all.firstOrNull { DriveTree.fileId(it.path) == file.id }?.let(onPlay)
      }
      Kind.Photo -> photoAt = file.id
      Kind.Torrent -> scope.launch {
        try {
          app.torrents.offered.value = TorrentSource.ofFile(file.name, drive.read(DriveTree.path(file)))
        } catch (_: IOException) {
          note = "Google Drive did not send “${file.name}”. Try again."
        }
      }
      else -> note = "“${file.name}” can't be opened here. The app opens videos, music, photos and torrents from Google Drive."
    }
  }

  AmbientBackground()
  Column(Modifier.fillMaxSize().padding(start = EdgeH, end = EdgeH, top = EdgeTop, bottom = EdgeBottom)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      if (layout.isNarrow) RoundButton(Icons.Back, "Back", LocalBack.current, size = 48.dp, iconSize = 24.dp)
      Column(Modifier.weight(1f)) {
        Text(name, style = if (layout.isNarrow) Type.Section else Type.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (id != DriveTree.ROOT) Text("Google Drive", style = Type.Note, color = Quiet)
      }
      RoundButton(Icons.Refresh, "Look again", { tries++ })
    }
    note?.let { Text(it, Modifier.padding(top = 10.dp), style = Type.Body, color = Quiet) }
    val problem = trouble
    when {
      problem != null && files == null -> {
        Text(problem, Modifier.padding(top = 20.dp), style = Type.Body, color = Alarm)
        val again = remember { FocusRequester() }
        FocusFirst(again)
        PillButton("Try again", { tries++ }, Modifier.padding(top = 18.dp).focusRequester(again), Icons.Refresh, isMain = true)
      }
      files == null -> Waiting(Modifier.padding(top = 30.dp, start = 16.dp))
      shown.isEmpty() -> Text("This folder is empty.", Modifier.padding(top = 20.dp), style = Type.Body, color = Quiet)
      else -> LazyColumn(
        Modifier.padding(top = 14.dp).fillMaxSize().then(if (Look.isMaterial) Modifier else Modifier.panel(Panel.List, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp))),
        rememberLazyListState(), contentPadding = PaddingValues(6.dp), verticalArrangement = Arrangement.spacedBy(if (Look.isMaterial) 4.dp else 0.dp),
      ) {
        itemsIndexed(shown, key = { _, it -> it.id }) { index, file ->
          val isStart = focus.initial == null && index == 0
          val start = remember { FocusRequester() }
          if (isStart) FocusFirst(start)
          DriveFileRow(file, index, shown.size, (if (isStart) Modifier.focusRequester(start) else Modifier).remembered(focus, file.id)) { open(file) }
        }
      }
    }
  }
}

@Composable
private fun DriveFileRow(file: DriveFile, index: Int, count: Int, modifier: Modifier, onClick: () -> Unit) {
  val layout = LocalLayout.current
  var isFocused by remember { mutableStateOf(false) }
  val size = if (file.sizeBytes > 0) formatSize(file.sizeBytes) else ""
  val date = if (file.modifiedMillis > 0) formatDate(file.modifiedMillis) else ""
  Pressable(onClick, modifier.fillMaxWidth().heightIn(min = if (layout.isTv) 52.dp else 62.dp).onFocusChanged { isFocused = it.isFocused }, rowShape(index, count), rest = Panel.List.takeIf { Look.isMaterial }, lift = if (Look.isMaterial) 1.015f else 1f) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
      Icon(file.kind.sign, null, Modifier.size(24.dp))
      Column(Modifier.weight(1f)) {
        Text(file.name, if (isFocused) Modifier.basicMarquee() else Modifier, style = Type.Button, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        val about = listOf(size, date).filter { it.isNotEmpty() }.joinToString(" · ")
        if (layout.isNarrow && about.isNotEmpty()) Text(about, Modifier.padding(top = 2.dp), style = Type.Note, maxLines = 1)
      }
      if (!layout.isNarrow) {
        Text(date, style = Type.Note, maxLines = 1)
        Text(size, Modifier.width(74.dp), style = Type.Note, maxLines = 1, textAlign = TextAlign.End)
      }
    }
  }
}
