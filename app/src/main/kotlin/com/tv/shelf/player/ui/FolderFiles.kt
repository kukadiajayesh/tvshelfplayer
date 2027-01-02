package com.tv.shelf.player.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.edit.Edit
import com.tv.shelf.player.files.Clash
import com.tv.shelf.player.files.Entry
import com.tv.shelf.player.files.Held
import com.tv.shelf.player.files.Kind
import com.tv.shelf.player.files.Order
import com.tv.shelf.player.files.TextFile
import com.tv.shelf.player.files.childOf
import com.tv.shelf.player.files.describe
import com.tv.shelf.player.files.soundsIn
import com.tv.shelf.player.files.videosIn
import com.tv.shelf.player.photos.Album
import com.tv.shelf.player.photos.Photo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What happens outside of the file explorer. */
class FileActions(val onFolder: (Entry) -> Unit, val onPlay: (Video) -> Unit, /** Null if there is only the built-in player. */ val onPlayWith: ((Video) -> Unit)?)

val KeyEvent.isOk get() = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

val Entry.sign: ImageVector get() = if (isFolder && path.isEmpty()) Icons.Drive else kind.sign
val Kind.sign: ImageVector get() = when (this) {
  Kind.Folder -> Icons.Folder
  Kind.Video -> Icons.Film
  Kind.Sound -> Icons.Music
  Kind.Photo -> Icons.Photos
  Kind.Text, Kind.Document -> Icons.Text
  Kind.Torrent -> Icons.Torrent
  Kind.Archive -> Icons.Archive
  Kind.Other -> Icons.File
}
/** "Video, MKV" or just "Folder". */
val Entry.kindName get() = if (extension.isEmpty() || extension.length > 5) kind.label else "${kind.label}, ${extension.uppercase()}"
private val Entry.note get() = listOf(if (isFolder) "" else formatSize(sizeBytes), formatDate(modifiedMillis)).filter { it.isNotEmpty() }.joinToString(" · ")

private fun Entry.asPhoto() = Photo(share, path, sizeBytes, modifiedMillis)

/** Null for what has no picture, and until it is there. */
@Composable
private fun rememberFilePicture(entry: Entry): Bitmap? = when (entry.kind) {
  Kind.Photo -> rememberPhoto(remember(entry) { entry.asPhoto() })
  Kind.Video -> rememberPicture(remember(entry) { videosIn(listOf(entry)).single() }, null)
  else -> null
}

/** What was found so far. */
private class FoundFiles(val entries: List<Entry> = emptyList(), val isLooking: Boolean = false, val note: String? = null)

/** What is asked right now, over everything else. */
private sealed interface Asked {
  class NewFolder : Asked
  class Rename(val entry: Entry) : Asked
  class Delete(val entries: List<Entry>) : Asked
  class Details(val entries: List<Entry>) : Asked
  class Clashes(val held: Held, val names: List<Entry>) : Asked
  class Convert(val entry: Entry) : Asked
  class Split(val entry: Entry) : Asked
  class Clean(val entry: Entry) : Asked
  class Join(val entries: List<Entry>) : Asked
}

/** The one with this [id], or else the one in its place, [at]. Only in a list from after the change number [since]. */
private class Wish(val id: String?, val at: Int, val since: Int)

/** A menu that is open, and where it comes from. For [entry], or for the whole folder. */
private class OpenMenu(val from: Rect, val entry: Entry? = null, val isSorting: Boolean = false, val isEditing: Boolean = false)

/** One folder of a PC, with everything that can be done with what is in it. */
@Composable
fun FolderFilesScreen(folder: Entry, actions: FileActions) {
  val context = LocalContext.current
  val app = context.app
  val explorer = app.explorer
  val layout = LocalLayout.current
  val scope = rememberCoroutineScope()
  val needsFocus = rememberNeedsFocus()
  val back = LocalBack.current
  val changes by explorer.changes.collectAsStateWithLifecycle()
  val held by explorer.held.collectAsStateWithLifecycle()
  val work by explorer.work.collectAsStateWithLifecycle()
  val isBusy = work.let { it != null && it.end == null }

  /** Null until the PC has answered. */
  var listing by remember { mutableStateOf(explorer.known(folder)) }
  var tries by remember { mutableIntStateOf(0) }
  /** Null unless the viewer is searching. */
  var query by rememberSaveable { mutableStateOf<String?>(null) }
  var found by remember { mutableStateOf(FoundFiles()) }
  LaunchedEffect(query, changes, explorer.showsHidden) {
    val word = query?.trim().orEmpty()
    if (word.length < 2) {
      found = FoundFiles()
      return@LaunchedEffect
    }
    // Not for every letter.
    delay(400)
    found = FoundFiles(isLooking = true)
    val note = explorer.search(folder, word) { found = FoundFiles(it, isLooking = true) }
    found = FoundFiles(found.entries, note = note)
  }
  val shown = remember(listing, found, query != null, explorer.order, explorer.isDown, explorer.showsHidden) {
    if (query != null) found.entries else explorer.order.sort(listing?.entries.orEmpty().filter { explorer.showsHidden || !it.isHidden }, explorer.isDown)
  }

  /** The ids of what is picked, or null unless the viewer is picking. */
  var picked by remember { mutableStateOf<Set<String>?>(null) }
  val chosen = shown.filter { it.id in picked.orEmpty() }
  var menu by remember { mutableStateOf<OpenMenu?>(null) }
  /** Still there while the menu goes away. */
  var lastMenu by remember { mutableStateOf(OpenMenu(Rect.Zero)) }
  menu?.let { lastMenu = it }
  var asked by remember { mutableStateOf<Asked?>(null) }
  var problem by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(problem) {
    if (problem == null) return@LaunchedEffect
    delay(8_000)
    problem = null
  }
  var photoAt by rememberSaveable { mutableStateOf<String?>(null) }
  var text by remember { mutableStateOf<Entry?>(null) }

  // Where the selection was last, by its id and, if that is gone, by its place in the list.
  var lastId by rememberSaveable { mutableStateOf<String?>(null) }
  var lastAt by rememberSaveable { mutableIntStateOf(0) }
  fun place() = shown.indexOfFirst { it.id == lastId }.let { if (it >= 0) it else lastAt.coerceIn(0, maxOf(shown.lastIndex, 0)) }
  val current = place()
  val target = remember { FocusRequester() }
  val more = remember { FocusRequester() }
  /** Whether the selection belongs into the list, and not to one of the buttons above it. */
  var isInList by remember { mutableStateOf(true) }
  var hasFocus by remember { mutableStateOf(false) }
  /** Where the selection has to go in a list that has changed. When what had it disappears, Android hands it to just any other. */
  var wish by remember { mutableStateOf<Wish?>(null) }
  /** What [changes] was when the list was made. */
  var listedAt by remember { mutableIntStateOf(-1) }
  LaunchedEffect(changes, tries) {
    val now = changes
    val next = explorer.list(folder)
    if (wish == null && isInList && lastId != null && next.entries != listing?.entries) wish = Wish(lastId, lastAt, now)
    listing = next
    listedAt = now
  }

  val toOpen by explorer.toOpen.collectAsStateWithLifecycle()
  LaunchedEffect(toOpen) {
    val intent = toOpen ?: return@LaunchedEffect
    explorer.toOpen.value = null
    try {
      context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
      problem = "No app on this device opens this kind of file."
    }
  }

  /** Only one thing at a time is copied or deleted. */
  fun unlessBusy(action: () -> Unit) {
    if (isBusy) problem = "Something is still being ${work?.task?.done}. Wait for it, or stop it first." else action()
  }
  val pickFiles = rememberLauncherForActivityResult(OpenMultipleDocuments()) { if (it.isNotEmpty()) unlessBusy { explorer.send(it, folder) } }
  var toSave by remember { mutableStateOf(emptyList<Entry>()) }
  val askToSave = rememberLauncherForActivityResult(RequestPermission()) { if (it) explorer.save(toSave) else problem = "Without this permission the app can't save files on this device." }
  fun save(entries: List<Entry>) = unlessBusy {
    toSave = entries
    if (Build.VERSION.SDK_INT >= 29 || context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) explorer.save(entries)
    else askToSave.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
  }
  fun hold(entries: List<Entry>, isMove: Boolean) {
    problem = explorer.hold(entries, isMove)
    if (problem == null) picked = null
  }
  fun put(what: Held) = unlessBusy {
    scope.launch {
      explorer.clashes(what, folder).fold(
        { if (it.isEmpty()) explorer.put(what, folder, Clash.KeepBoth) else asked = Asked.Clashes(what, it) },
        { problem = it.message },
      )
    }
  }
  /** A video with the others in its folder after it, as far as they are known here. */
  fun videoOf(entry: Entry): Video {
    val all = shown.filter { it.folder == entry.folder }.let { if (entry.kind == Kind.Sound) soundsIn(it) else videosIn(listing?.entries.orEmpty().filter { other -> other.kind == Kind.Text || other in it }.ifEmpty { it }) }
    val video = all.firstOrNull { it.id == entry.id } ?: (if (entry.kind == Kind.Sound) soundsIn(listOf(entry)) else videosIn(listOf(entry))).single()
    explorer.offer(if (video in all) all else listOf(video))
    // One in the library the app knows better, with its series and what was watched of it on Google Drive.
    return app.library.state.value.videos.firstOrNull { it.id == video.id } ?: video
  }
  fun open(entry: Entry) {
    when (entry.kind) {
      Kind.Folder -> actions.onFolder(entry)
      Kind.Video, Kind.Sound -> actions.onPlay(videoOf(entry))
      Kind.Photo -> photoAt = entry.id
      Kind.Text -> text = entry
      Kind.Torrent -> scope.launch { explorer.torrent(entry).fold({ app.torrents.offered.value = it }, { problem = it.message }) }
      else -> unlessBusy { explorer.openElsewhere(entry) }
    }
  }
  fun toggle(entry: Entry) { picked = picked.orEmpty().let { if (entry.id in it) it - entry.id else it + entry.id } }
  fun stopSearching() {
    query = null
    isInList = true
  }

  BackHandler(picked != null || query != null) { if (picked != null) picked = null else stopSearching() }

  val photos = if (photoAt == null) emptyList() else shown.filter { it.kind == Kind.Photo }
  val photo = photos.indexOfFirst { it.id == photoAt }
  if (photo >= 0) {
    BackHandler { photoAt = null }
    PhotoViewer(
      remember(photos) { Album(folder.share, folder.path, folder.name, photos.map { it.asPhoto() }) }, photo,
      onShown = { index -> photos.getOrNull(index)?.let { photoAt = it.id; lastId = it.id } }, onClose = { photoAt = null },
    )
    return
  }
  text?.let { TextScreen(it) { text = null }; return }

  val grid = rememberLazyGridState()
  LaunchedEffect(shown, listedAt, isInList, menu == null, asked == null) {
    if (shown.isEmpty() || menu != null || asked != null) return@LaunchedEffect
    val wanted = wish
    // The list with it is still on its way.
    if (wanted != null && listedAt < wanted.since) return@LaunchedEffect
    if (!needsFocus() || wanted == null && (!isInList || hasFocus)) {
      wish = null
      return@LaunchedEffect
    }
    val at = if (wanted == null) place() else shown.indexOfFirst { it.id == wanted.id }.let { if (it >= 0) it else wanted.at.coerceIn(shown.indices) }
    // Android may hand the selection to another at any moment while the list changes, so it takes more than one attempt.
    for (attempt in 1..8) {
      lastId = shown[at].id
      lastAt = at
      if (grid.layoutInfo.visibleItemsInfo.none { it.index == at }) grid.scrollToItem(at)
      withFrameNanos {}
      runCatching { target.requestFocus() }
      withFrameNanos {}
      if (attempt > 2 && hasFocus && lastId == shown[at].id) break
    }
    wish = null
  }
  val isEmpty = listing != null && shown.isEmpty() && query == null
  LaunchedEffect(isEmpty) { if (isEmpty && needsFocus()) runCatching { more.requestFocus() } }

  // The menu opens while OK is still held down. Its repeats are not meant for what is selected in it.
  Box(Modifier.fillMaxSize().onPreviewKeyEvent { menu != null && it.isOk && it.nativeKeyEvent.repeatCount > 0 }) {
    var moreAt by remember { mutableStateOf(Rect.Zero) }
    var paneAt by remember { mutableStateOf(Rect.Zero) }
    Layered(behind = {
      AmbientBackground()
      Column(Modifier.fillMaxSize().imePadding().padding(start = EdgeH, end = EdgeH, top = EdgeTop, bottom = EdgeBottom)) {
        Column(Modifier.onFocusChanged { if (it.hasFocus) isInList = false }) {
          Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (layout.isNarrow) RoundButton(Icons.Back, "Back", { if (query != null) stopSearching() else back() }, size = 48.dp, iconSize = 24.dp)
            val word = query
            if (word != null) {
              val field = remember { FocusRequester() }
              LaunchedEffect(Unit) { if (word.isEmpty()) field.requestFocus() }
              Field("Search in ${folder.name}", word, { query = it }, Modifier.weight(1f).focusRequester(field), hint = "Search in ${folder.name}", imeAction = ImeAction.Done) { isFocused, content ->
                Row(Modifier.heightIn(min = 50.dp).panel(Panel.Bar, CircleShape).fieldFrame(isFocused, CircleShape, Color.Transparent).padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                  Icon(Icons.Search, null, Modifier.size(22.dp), tint = fieldInk(isFocused))
                  content()
                }
              }
              if (found.isLooking) Waiting(dot = 6.dp)
              RoundButton(Icons.Close, "Stop searching", ::stopSearching)
            } else {
              Column(Modifier.weight(1f)) {
                Text(folder.name, style = if (layout.isNarrow) Type.Section else Type.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val place = placeOf(folder)
                if (place != folder.name) Text(place, style = Type.Note, color = Quiet, maxLines = 1, overflow = TextOverflow.StartEllipsis)
              }
              RoundButton(Icons.Search, "Search in this folder", { query = "" })
              RoundButton(Icons.More, "More", { menu = OpenMenu(moreAt) }, Modifier.focusRequester(more).onGloballyPositioned { moreAt = it.boundsInRoot() })
            }
          }
          val hand = held
          if (picked != null) Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Text(if (chosen.isEmpty()) "Pick files and folders" else "${chosen.size} picked", Modifier.padding(end = 6.dp), style = Type.Button)
            if (chosen.isNotEmpty()) {
              PillButton("Copy", { hold(chosen, isMove = false) }, icon = Icons.Panes)
              PillButton("Move", { hold(chosen, isMove = true) }, icon = Icons.Move)
              PillButton("Delete", { unlessBusy { asked = Asked.Delete(chosen) } }, icon = Icons.Trash)
              PillButton("Save on this device", { save(chosen); picked = null }, icon = Icons.Torrent)
              if (chosen.size > 1 && chosen.all { it.kind == Kind.Video }) PillButton("Join", { unlessBusy { asked = Asked.Join(chosen) } }, icon = Icons.Film)
              PillButton("Details", { asked = Asked.Details(chosen) })
            }
            if (chosen.size < shown.size) PillButton("All", { picked = shown.map { it.id }.toSet() })
            PillButton("Done", { picked = null; isInList = true })
          } else if (hand != null && query == null) Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            PillButton("${if (hand.isMove) "Move" else "Copy"} ${describe(hand.entries).take(40)} here", { put(hand) }, icon = if (hand.isMove) Icons.Move else Icons.Panes, isMain = true)
            PillButton("Cancel", { explorer.letGo(); isInList = true })
          }
          val note = problem ?: (if (query != null) found.note ?: "Nothing found.".takeIf { !found.isLooking && found.entries.isEmpty() && query.orEmpty().trim().length >= 2 } else null)
          if (note != null) Text(note, Modifier.padding(top = 10.dp), style = Type.Body, color = if (problem != null) Alarm else Quiet)
        }

        Row(Modifier.padding(top = 14.dp).weight(1f).fillMaxWidth(), Arrangement.spacedBy(28.dp)) {
          val trouble = listing?.problem
          Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopStart) {
            when {
              trouble != null && query == null -> Column(Modifier.widthIn(max = 620.dp)) {
                Text(trouble, style = Type.Body, color = Alarm)
                val again = remember { FocusRequester() }
                FocusFirst(again)
                PillButton("Try again", { listing = null; tries++ }, Modifier.padding(top = 18.dp).focusRequester(again), Icons.Refresh, isMain = true)
              }
              listing == null && query == null -> Waiting(Modifier.padding(16.dp))
              isEmpty -> Text(if (listing?.entries.isNullOrEmpty()) "This folder is empty." else "There are only hidden files in this folder.", Modifier.padding(8.dp), style = Type.Body, color = Quiet)
              shown.isEmpty() -> {}
              else -> {
                val isTiles = explorer.isTiles
                val columns = if (!isTiles) 1 else if (layout.isTv) 3 else layout.columns
                LazyVerticalGrid(
                  GridCells.Fixed(columns),
                  Modifier.fillMaxSize().then(if (isTiles || Look.isMaterial) Modifier else Modifier.panel(Panel.List, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp)))
                    .onFocusChanged { hasFocus = it.hasFocus; if (it.hasFocus) isInList = true },
                  grid, contentPadding = if (isTiles) PaddingValues(horizontal = 14.dp, vertical = 12.dp) else PaddingValues(6.dp),
                  horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalArrangement = Arrangement.spacedBy(if (isTiles) 18.dp else if (Look.isMaterial) 4.dp else 0.dp),
                ) {
                  itemsIndexed(shown, key = { _, it -> it.id }, contentType = { _, _ -> isTiles }) { index, entry ->
                    var place by remember { mutableStateOf(Rect.Zero) }
                    val modifier = (if (index == current) Modifier.focusRequester(target) else Modifier)
                      .onFocusChanged { if (it.hasFocus) { lastId = entry.id; lastAt = index } }
                      .onGloballyPositioned { place = it.boundsInRoot() }
                    val isPicked = picked?.contains(entry.id)
                    // On a TV beside the list, where there is more room than below a row in the middle of the screen.
                    fun openMenu() {
                      lastId = entry.id
                      menu = OpenMenu(if (layout.isTv) Rect(Offset(paneAt.left, paneAt.top - 14f), Size(1f, 1f)) else place, entry)
                    }
                    val onOpen = { if (picked != null) toggle(entry) else { lastId = entry.id; lastAt = index; open(entry) } }
                    // Under a finger holding picks, as in other apps. There is a button for the menu.
                    val onHold = { if (picked != null) toggle(entry) else if (layout.isTv) openMenu() else picked = setOf(entry.id) }
                    val where = if (query == null) null else placeOf(entry.copy(path = entry.folder, isFolder = true))
                    if (isTiles) FileTile(entry, isPicked, onOpen, onHold, modifier)
                    else FileRow(entry, where, index, shown.size, isPicked, onOpen, onHold, if (layout.isTv || picked != null) null else ::openMenu, modifier)
                  }
                }
              }
            }
          }
          if (layout.isTv) Box(Modifier.width(280.dp).fillMaxHeight().onGloballyPositioned { paneAt = it.boundsInRoot() }) { shown.getOrNull(current)?.let { About(it, isPicking = picked != null) } }
        }
        work?.let { WorkBar(it, Modifier.padding(top = 12.dp)) }
      }
    }, Modifier.fillMaxSize()) {
      val close = { menu = null }
      Menu(
        menu != null, lastMenu.from, title = lastMenu.entry?.name ?: if (lastMenu.isSorting) "Sort by" else null,
        choices = when {
          lastMenu.isSorting -> Order.entries.map { order ->
            val isNow = order == explorer.order
            Choice(order.label, if (!isNow) "" else if (explorer.isDown) order.down else order.up, isChosen = isNow) { explorer.sortBy(order) }
          }
          lastMenu.isEditing -> lastMenu.entry?.let { entry ->
            listOf(
              Choice("Convert", "To another format, or smaller") { close(); unlessBusy { asked = Asked.Convert(entry) } },
              Choice("Extract the sound", "As a file for any music player") { close(); unlessBusy { explorer.edit(entry, Edit.Sound) } },
              Choice("Split", "Into parts, or cut out a piece") { close(); unlessBusy { asked = Asked.Split(entry) } },
              Choice("Remove noise", "Grain in the picture, hiss in the sound") { close(); unlessBusy { asked = Asked.Clean(entry) } },
              Choice("Join with others", "Pick them, then press Join") { close(); picked = setOf(entry.id) },
            )
          }.orEmpty()
          else -> lastMenu.entry?.let { entry ->
            listOfNotNull(
              Choice("Open") { close(); open(entry) },
              actions.onPlayWith?.takeIf { entry.kind == Kind.Video }?.let { playWith -> Choice("Play with…") { close(); playWith(videoOf(entry)) } },
              Choice("Edit the video") { menu = OpenMenu(lastMenu.from, entry, isEditing = true) }.takeIf { entry.kind == Kind.Video },
              Choice("Open in another app") { close(); unlessBusy { explorer.openElsewhere(entry) } }.takeIf { !entry.isFolder && entry.kind != Kind.Video && !entry.opensElsewhere },
              Choice("Copy") { close(); hold(listOf(entry), isMove = false) },
              Choice("Move") { close(); hold(listOf(entry), isMove = true) },
              Choice("Rename") { close(); asked = Asked.Rename(entry) },
              Choice("Delete") { close(); unlessBusy { asked = Asked.Delete(listOf(entry)) } },
              Choice("Save on this device") { close(); save(listOf(entry)) },
              Choice("Pick several") { close(); picked = setOf(entry.id) },
              Choice("Details") { close(); asked = Asked.Details(listOf(entry)) },
            )
          } ?: listOfNotNull(
            Choice("New folder") { close(); asked = Asked.NewFolder() },
            Choice("Add files from this device") {
              close()
              try {
                pickFiles.launch(arrayOf("*/*"))
              } catch (_: ActivityNotFoundException) {
                problem = "This device has no app to pick files with."
              }
            }.takeIf { !layout.isTv },
            Choice("Pick several") { close(); picked = emptySet(); isInList = true }.takeIf { shown.isNotEmpty() },
            Choice("Sort by ${explorer.order.label.lowercase()}", if (explorer.isDown) explorer.order.down else explorer.order.up) { menu = OpenMenu(lastMenu.from, isSorting = true) },
            Choice("Pictures instead of a list", isChosen = explorer.isTiles) { explorer.isTiles = !explorer.isTiles },
            Choice("Hidden files", isChosen = explorer.showsHidden) { explorer.showsHidden = !explorer.showsHidden },
            Choice("Details") { close(); asked = Asked.Details(listOf(folder)) },
            Choice("Look again") { close(); tries++ },
          )
        },
        onClose = close, opener = if (lastMenu.entry != null) target else more, page = lastMenu.isEditing to lastMenu.isSorting,
      )
    }
  }

  when (val now = asked) {
    null -> {}
    is Asked.NewFolder -> NameQuestion(Icons.NewFolder, "New folder", "", "Create", { name -> explorer.createFolder(folder, name).also { if (it == null) wish = Wish("${folder.share}\\${childOf(folder.path, name)}", 0, explorer.changes.value) } }) { asked = null }
    is Asked.Rename -> NameQuestion(now.entry.sign, "Rename", now.entry.name, "Rename", { name ->
      explorer.rename(now.entry, name).also { if (it == null) wish = Wish("${now.entry.share}\\${childOf(now.entry.folder, name)}", lastAt, explorer.changes.value) }
    }) { asked = null }
    is Asked.Delete -> DeleteQuestion(now.entries, { explorer.delete(it, now.entries); asked = null; picked = null }) { asked = null }
    is Asked.Details -> DetailsQuestion(now.entries) { asked = null }
    is Asked.Convert -> ConvertQuestion(now.entry, { explorer.edit(now.entry, it); asked = null }) { asked = null }
    is Asked.Split -> SplitQuestion(now.entry, { explorer.edit(now.entry, it); asked = null }) { asked = null }
    is Asked.Clean -> CleanQuestion(now.entry, { explorer.edit(now.entry, it); asked = null }) { asked = null }
    is Asked.Join -> JoinQuestion(now.entries, { explorer.join(it); asked = null; picked = null }) { asked = null }
    is Asked.Clashes -> ClashQuestion(now.names, placeOf(folder), now.held.isMove, { explorer.put(now.held, folder, it); asked = null }) { asked = null }
  }
}

/** Nothing in the app itself shows it. */
private val Entry.opensElsewhere get() = kind == Kind.Document || kind == Kind.Archive || kind == Kind.Other

@Composable
private fun FileRow(entry: Entry, where: String?, index: Int, count: Int, isPicked: Boolean?, onOpen: () -> Unit, onHold: () -> Unit, onMore: (() -> Unit)?, modifier: Modifier) {
  val layout = LocalLayout.current
  var isFocused by remember { mutableStateOf(false) }
  Pressable(
    onOpen, modifier.fillMaxWidth().heightIn(min = if (layout.isTv) 52.dp else 62.dp).onFocusChanged { isFocused = it.isFocused }.picking(isPicked), rowShape(index, count), rest = Panel.List.takeIf { Look.isMaterial }, lift = if (Look.isMaterial) 1.015f else 1f, onHold = onHold,
  ) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = if (onMore != null) 4.dp else 16.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
      if (isPicked != null) Icon(if (isPicked) Icons.Check else Icons.Plus, null, Modifier.size(22.dp).then(if (isPicked) Modifier else Modifier.alpha(0.3f)))
      Icon(entry.sign, null, Modifier.size(24.dp).then(if (entry.isHidden) Modifier.alpha(0.5f) else Modifier))
      val isWide = !layout.isNarrow && where == null
      Column(Modifier.weight(1f)) {
        Text(entry.name, if (isFocused) Modifier.basicMarquee() else Modifier, style = Type.Button, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        val note = where ?: entry.note
        if (!isWide && note.isNotEmpty()) Text(note, Modifier.padding(top = 2.dp), style = Type.Note, maxLines = 1, overflow = TextOverflow.StartEllipsis)
      }
      if (isWide) {
        Text(formatDate(entry.modifiedMillis), style = Type.Note, maxLines = 1)
        Text(if (entry.isFolder) "" else formatSize(entry.sizeBytes), Modifier.width(74.dp), style = Type.Note, maxLines = 1, textAlign = TextAlign.End)
      }
      if (onMore != null) Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onMore).semantics { contentDescription = "More for ${entry.name}" }, contentAlignment = Alignment.Center) { Icon(Icons.More, null, Modifier.size(22.dp)) }
    }
  }
}

/** Says whether it is picked, while the viewer is picking. */
private fun Modifier.picking(isPicked: Boolean?) = if (isPicked == null) this else semantics {
  selected = isPicked
  stateDescription = if (isPicked) "Picked" else "Not picked"
}

@Composable
private fun FileTile(entry: Entry, isPicked: Boolean?, onOpen: () -> Unit, onHold: () -> Unit, modifier: Modifier) {
  Box(modifier.picking(isPicked)) {
    PictureCard(entry.name, entry.note, rememberFilePicture(entry), onOpen, Modifier, onHold = onHold, holdLabel = "More", sign = entry.sign)
    if (isPicked == true) Box(Modifier.padding(10.dp).size(30.dp).background(Lit, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Check, null, Modifier.size(20.dp), tint = OnLit) }
  }
}

/** Beside the list on a TV: what is selected there. */
@Composable
private fun About(entry: Entry, isPicking: Boolean) {
  Column {
    val picture = rememberFilePicture(entry)
    if (picture != null) Image(remember(picture) { picture.asImageBitmap() }, null, Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop)
    else Icon(entry.sign, null, Modifier.size(64.dp))
    Text(breakable(entry.name), Modifier.padding(top = 14.dp), style = Type.Section, maxLines = 4, overflow = TextOverflow.Ellipsis)
    Text(entry.kindName, Modifier.padding(top = 8.dp), style = Type.Note, color = Quiet)
    if (entry.note.isNotEmpty()) Text(entry.note, Modifier.padding(top = 2.dp), style = Type.Note, color = Quiet)
    Text(if (isPicking) "OK picks it" else "Hold OK for more", Modifier.padding(top = 14.dp), style = Type.Note, color = Quiet)
  }
}

/** A text file, to read and not to change. */
@Composable
private fun TextScreen(entry: Entry, onClose: () -> Unit) {
  BackHandler(onBack = onClose)
  val explorer = LocalContext.current.app.explorer
  val layout = LocalLayout.current
  val file by produceState<Result<TextFile>?>(null, entry) { value = explorer.text(entry) }
  val list = rememberLazyListState()
  val scope = rememberCoroutineScope()
  val focus = remember { FocusRequester() }
  var height by remember { mutableFloatStateOf(0f) }
  FocusFirst(focus)
  AmbientBackground(shade = 0.76f)
  Column(Modifier.fillMaxSize().padding(start = EdgeH, end = EdgeH, top = EdgeTop)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
      if (!layout.isTv) RoundButton(Icons.Back, "Back", onClose, size = 48.dp, iconSize = 24.dp)
      Text(entry.name, Modifier.weight(1f), style = if (layout.isNarrow) Type.Section else Type.Title, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
    val shown = file?.getOrNull()
    val problem = file?.exceptionOrNull()?.message
    // With a remote nothing in it can be selected. Up and down move the text instead.
    Box(
      Modifier.padding(top = 14.dp).fillMaxSize().onGloballyPositioned { height = it.size.height.toFloat() }.onKeyEvent { event ->
        val by = when (event.key) {
          Key.DirectionDown -> 0.4f
          Key.DirectionUp -> -0.4f
          Key.PageDown, Key.ChannelDown -> 0.9f
          Key.PageUp, Key.ChannelUp -> -0.9f
          else -> return@onKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown) scope.launch { list.animateScrollBy(height * by) }
        true
      }.focusRequester(focus).focusable(),
    ) {
      when {
        problem != null -> Text(problem, style = Type.Body, color = Alarm)
        shown == null -> Waiting(Modifier.padding(16.dp))
        else -> {
          val lines = remember(shown) { shown.text.split('\n').flatMap { if (it.length <= LONGEST_LINE) listOf(it) else it.chunked(LONGEST_LINE) } }
          LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = EdgeBottom + 20.dp)) {
            items(lines) { Text(it, style = Type.Body.copy(fontFamily = FontFamily.Monospace, fontSize = Type.Note.fontSize, lineHeight = Type.Note.lineHeight * 1.1f)) }
            if (shown.isCut) item { Text("The file goes on. Save it on this device to read the rest.", Modifier.padding(top = 16.dp), style = Type.Body, color = Quiet) }
          }
        }
      }
    }
  }
}

/** Longer ones would take too long to lay out. */
private const val LONGEST_LINE = 2_000
