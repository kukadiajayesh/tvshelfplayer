package com.tv.shelf.player.ui

import android.content.ClipboardManager
import android.net.ConnectivityManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.torrent.FoundTorrent
import com.tv.shelf.player.torrent.FoundTorrents
import com.tv.shelf.player.torrent.SavedTorrent
import com.tv.shelf.player.torrent.TORRENT_SHARE
import com.tv.shelf.player.torrent.TorrentSource
import com.tv.shelf.player.torrent.TorrentState
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens a torrent, from a link or a file on a PC, and shows the videos in it. It is only kept as long as this screen. */
@Composable
fun TorrentScreen(progress: Map<String, Progress>, onPlay: (Video) -> Unit) {
  val app = LocalContext.current.app
  val torrents = app.torrents
  val state by torrents.state.collectAsStateWithLifecycle()
  val offered by torrents.offered.collectAsStateWithLifecycle()
  val screen = LocalLayout.current
  val activity = LocalActivity.current
  DisposableEffect(Unit) {
    torrents.enter()
    onDispose {
      val isComingBack = activity?.isChangingConfigurations == true
      if (!isComingBack) torrents.offered.value = null
      torrents.leave(isComingBack)
    }
  }

  AmbientBackground()
  Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
    Column(
      Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState())
        .padding(start = EdgeH, end = EdgeH, top = EdgeTop + if (screen.isNarrow) 64.dp else 0.dp, bottom = EdgeBottom),
    ) {
      val new = offered
      if (new != null && state != TorrentState.None) PanelList(Modifier.padding(bottom = 26.dp)) { Line(Icons.Torrent, new.name, "From another app. Press to open it instead.", 0, 1) { torrents.open(new) } }
      // Other parts have the selection first, so nothing may be left of the ones before.
      when (val now = state) {
        TorrentState.None -> key("choose") { Choose(offered, progress, torrents::open) }
        is TorrentState.Looking -> key("looking") {
          Heading(now.name, if (now.peers == 0) "Looking for others who have it. This can take a minute or two." else "Asking what is in it. Connected to ${others(now.peers)}.")
          Waiting(Modifier.padding(top = 30.dp))
          Row(Modifier.padding(top = 34.dp), Arrangement.spacedBy(12.dp)) {
            First { PillButton("Cancel", torrents::close, it) }
            // Nobody has to wait for it.
            Later(torrents.source, torrents::close)
          }
        }
        is TorrentState.Ready -> key("ready") { Videos(now, progress, onPlay) { torrents.close() } }
        is TorrentState.Problem -> key("problem") {
          Heading(now.name, now.message, isProblem = true)
          Row(Modifier.padding(top = 30.dp), Arrangement.spacedBy(12.dp)) {
            First { PillButton("Open another", torrents::close, it, isMain = true) }
            Later(torrents.source)
          }
        }
      }
    }
    if (screen.isNarrow) BackButton(Modifier.align(Alignment.TopStart))
  }
}

private fun others(count: Int) = if (count == 1) "1 other" else "$count others"

@Composable
private fun Heading(title: String, text: String, isProblem: Boolean = false) {
  Text(breakable(title), style = Type.fitting(title, Type.Page), maxLines = 3, overflow = TextOverflow.Ellipsis)
  Text(text, Modifier.padding(top = 10.dp), style = Type.Body, color = if (isProblem) Alarm else Quiet)
}

/** Gives what is in it the selection as soon as it appears. */
@Composable
private fun First(modifier: Modifier = Modifier, content: @Composable (Modifier) -> Unit) {
  val first = remember { FocusRequester() }
  FocusFirst(first)
  Box(modifier) { content(Modifier.focusRequester(first)) }
}

/** Puts [source] on the list, or says that it is there. */
@Composable
private fun Later(source: TorrentSource?, onAdded: () -> Unit = {}) {
  val later = LocalContext.current.app.watchLater
  val list by later.list.collectAsStateWithLifecycle()
  if (source == null) return
  val isThere = list.any { it.id == source.id }
  PillButton(if (isThere) "On your list" else "Watch later", {
    if (!isThere) {
      later.add(source)
      onAdded()
    }
  }, icon = if (isThere) Icons.Check else Icons.Plus)
}

/** The torrents that were kept for another time, with how far the viewer got. */
@Composable
private fun LaterList(list: List<SavedTorrent>, progress: Map<String, Progress>, first: FocusRequester, onOpen: (SavedTorrent) -> Unit) {
  val later = LocalContext.current.app.watchLater
  /** Pressing the bin once by accident must not lose a link that was typed with a remote. */
  var toRemove by remember { mutableStateOf<String?>(null) }
  Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
    list.forEachIndexed { index, torrent ->
      key(torrent.id) {
        // In most links that is the same, so even before it was opened from here.
        val hash = torrent.hash ?: torrent.id
        val watched = progress.filterKeys { it.startsWith("$TORRENT_SHARE\\$hash\\") }.values.maxByOrNull { it.updatedAt }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
          PanelList(Modifier.weight(1f)) {
            Line(
              Icons.Play, torrent.name, if (toRemove == torrent.id) "Press the bin again to remove it from the list." else watched?.status() ?: "Not watched yet", 0, 1,
              if (index == 0) Modifier.focusRequester(first) else Modifier,
            ) { onOpen(torrent) }
          }
          RoundButton(Icons.Trash, if (toRemove == torrent.id) "Press again to remove ${torrent.name}" else "Remove ${torrent.name} from the list", {
            if (toRemove == torrent.id) later.remove(torrent.id) else toRemove = torrent.id
          })
        }
      }
    }
  }
}

@Composable
private fun Choose(offered: TorrentSource?, progress: Map<String, Progress>, onOpen: (TorrentSource) -> Unit) {
  val context = LocalContext.current
  val app = context.app
  val scope = rememberCoroutineScope()
  val layout = LocalLayout.current
  var link by rememberSaveable { mutableStateOf("") }
  var problem by remember { mutableStateOf<String?>(null) }
  var hasAdded by remember { mutableStateOf(false) }
  val later by app.watchLater.list.collectAsStateWithLifecycle()
  /** Null while still looking. */
  val found by produceState<FoundTorrents?>(null) { value = app.library.torrentFiles() }
  /** The file that the PC is sending just now. */
  var coming by remember { mutableStateOf<FoundTorrent?>(null) }
  val button = remember { FocusRequester() }
  val list = remember { FocusRequester() }
  val kept = remember { FocusRequester() }
  /** Whoever is doing something already must not be interrupted by a list that arrives late. */
  var hasActed by remember { mutableStateOf(offered != null || later.isNotEmpty()) }
  val needsFocus = rememberNeedsFocus()
  // What was kept to be watched is what most will have come for.
  if (offered == null) FocusFirst(remember { if (later.isNotEmpty()) kept else button })
  var count by remember { mutableStateOf(later.size) }
  LaunchedEffect(later.size) {
    // The selection was on the one that has gone.
    if (later.size < count && needsFocus()) {
      withFrameNanos {}
      (if (later.isNotEmpty()) kept else button).requestFocus()
    }
    count = later.size
  }
  LaunchedEffect(found) { if (found?.files?.isNotEmpty() == true && !hasActed && needsFocus()) list.requestFocus() }

  fun withLink(action: (TorrentSource) -> Unit) {
    val source = TorrentSource.ofLink(link)
    problem = if (source == null) "This is not a link to a torrent. It has to start with “magnet:”, or with “https://” and end in “.torrent”." else null
    source?.let(action)
  }

  Heading("Torrent", "Watch a video while it is still being downloaded, or keep it for later.")
  if (offered != null) {
    First(Modifier.padding(top = 20.dp)) { PanelList(it) { Line(Icons.Torrent, offered.name, "From another app. Press to open it.", 0, 1) { onOpen(offered) } } }
    Box(Modifier.padding(top = 10.dp)) { Later(offered) { app.torrents.offered.value = null } }
  }
  Row(Modifier.padding(top = 20.dp).onPreviewKeyEvent { hasActed = true; false }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Field("Link to a torrent", link, { link = it; problem = null; hasAdded = false }, Modifier.weight(1f), hint = "Magnet link", keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done) { isFocused, text ->
      Row(Modifier.heightIn(min = 54.dp).panel(Panel.Bar, CircleShape).fieldFrame(isFocused, CircleShape, Color.Transparent).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) { text() }
    }
    if (!layout.isTv && link.isBlank()) PillButton("Paste", {
      val copied = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
      link = copied.trim()
      hasAdded = false
      problem = if (copied.isBlank()) "Nothing has been copied." else null
    }, Modifier.focusRequester(button), height = 54.dp)
  }
  if (layout.isTv || link.isNotBlank()) Row(Modifier.padding(top = 12.dp).onPreviewKeyEvent { hasActed = true; false }, Arrangement.spacedBy(12.dp)) {
    PillButton("Open", { withLink(onOpen) }, if (layout.isTv) Modifier.focusRequester(button) else Modifier, Icons.Play, isMain = true)
    PillButton("Watch later", {
      withLink {
        app.watchLater.add(it)
        link = ""
        hasAdded = true
      }
    }, icon = Icons.Plus)
  }
  if (hasAdded) Text("Added to your list.", Modifier.padding(top = 10.dp), style = Type.Note, color = Quiet)
  problem?.let { Text(it, Modifier.padding(top = 10.dp), style = Type.Note, color = Alarm) }

  if (later.isNotEmpty()) {
    Text("Watch later", Modifier.padding(top = 28.dp), style = Type.Section)
    LaterList(later, progress, kept) { torrent ->
      scope.launch {
        val source = withContext(Dispatchers.IO) { app.watchLater.sourceOf(torrent) }
        if (source != null) onOpen(source) else problem = "“${torrent.name}” can't be opened any more. Remove it from the list and add it again."
      }
    }
  }

  Text("Torrent files on your PC", Modifier.padding(top = 28.dp), style = Type.Section)
  val files = found?.files
  val silent = found?.silent.orEmpty().joinToString(" and ")
  if (silent.isNotEmpty()) Text("$silent did not answer. Check that the PC is awake and on the same network.", Modifier.padding(top = 8.dp), style = Type.Body, color = Alarm)
  when {
    files == null -> Waiting(Modifier.padding(top = 18.dp), dot = 8.dp)
    files.isNotEmpty() -> PanelList(Modifier.padding(top = 12.dp).focusRequester(list)) {
      files.forEachIndexed { index, file ->
        Line(Icons.Torrent, file.name, if (file === coming) "Getting it from the PC…" else "In Downloads on ${file.drive}", index, files.size) {
          if (coming == null) scope.launch {
            coming = file
            problem = null
            try {
              onOpen(TorrentSource.ofFile(file.name, app.library.read(file.share, file.path, TorrentSource.MAX_FILE)))
            } catch (e: IOException) {
              problem = "The PC did not send “${file.name}”. Try again."
            } finally {
              coming = null
            }
          }
        }
      }
    }
    silent.isEmpty() -> Text("None. Put a .torrent file in the Downloads folder of a PC, and it appears here.", Modifier.padding(top = 8.dp), style = Type.Body, color = Quiet)
  }
  val isMetered = remember { context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }
  Text(
    "While you watch, parts of the video are also sent to others, and they can see the address of your network. When you leave this page that stops, and the video is deleted from this device. Only open what you are allowed to watch." +
      if (isMetered) " You seem to be on mobile data, and a movie is several gigabytes." else "",
    Modifier.padding(top = 28.dp), style = Type.Note, color = Quiet,
  )
}

@Composable
private fun Videos(torrent: TorrentState.Ready, progress: Map<String, Progress>, onPlay: (Video) -> Unit, onClose: () -> Unit) {
  val torrents = LocalContext.current.app.torrents
  var problem by remember { mutableStateOf<String?>(null) }
  // Where the viewer was, or else the first one.
  val start = remember(torrent) { torrent.videos.indexOfFirst { progress[it.id]?.isResumable == true }.coerceAtLeast(0) }
  Heading(torrent.name, if (torrent.videos.size == 1) "Playing starts as soon as the beginning has been downloaded." else "Choose what to watch. ${videoCount(torrent.videos.size)}.")
  problem?.let { Text(it, Modifier.padding(top = 10.dp), style = Type.Body, color = Alarm) }
  val first = remember { FocusRequester() }
  FocusFirst(first)
  PanelList(Modifier.padding(top = 20.dp)) {
    torrent.videos.forEachIndexed { index, video ->
      Line(Icons.Play, video.title.name, listOfNotNull(progress[video.id]?.status(), video.details).joinToString(" · "), index, torrent.videos.size, if (index == start) Modifier.focusRequester(first) else Modifier) {
        problem = torrents.whyNoRoom(video)
        if (problem == null) onPlay(video)
      }
    }
  }
  Row(Modifier.padding(top = 24.dp), Arrangement.spacedBy(12.dp)) {
    PillButton("Open another", onClose)
    Later(torrents.source)
  }
}

@Composable
private fun Line(icon: ImageVector, name: String, note: String, index: Int, count: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
  Pressable(onClick, modifier.fillMaxWidth().heightIn(min = 66.dp), rowShape(index, count), rest = Panel.List.takeIf { Look.isMaterial }, lift = 1.03f) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
      Icon(icon, null, Modifier.size(26.dp))
      Column(Modifier.weight(1f)) {
        Text(breakable(name), style = Type.Row, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(note, Modifier.padding(top = 3.dp), style = Type.Note)
      }
    }
  }
}
