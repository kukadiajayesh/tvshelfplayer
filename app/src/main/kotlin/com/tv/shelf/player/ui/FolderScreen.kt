package com.tv.shelf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.driveLetter
import com.tv.shelf.player.data.isOnGoogleDrive
import com.tv.shelf.player.movies.infoKey

internal val Folder.place get() = if (isOnGoogleDrive) "Google Drive" else "${driveLetter(share)?.let { "$it:" } ?: PcShare.name(share)}\\$path"

/** This folder and all folders in it, each with how deep it is. */
private fun Folder.tree(depth: Int = 0): List<Pair<Folder, Int>> = listOf(this to depth) + folders.flatMap { it.tree(depth + 1) }

/** A folder. The folders in it open right there, so the one that is open stays so when the device is turned. */
@Composable
fun FolderScreen(folder: Folder, all: AllInOne, progress: Map<String, Progress>, onVideo: (Video) -> Unit) {
  val tree = remember(folder) { folder.tree() }
  /** Null until the viewer opens one. */
  var openId by rememberSaveable { mutableStateOf<String?>(null) }
  val opened = tree.indexOfFirst { it.first.id == openId }
  if (LocalLayout.current.isNarrow) {
    val open = tree[opened.coerceAtLeast(0)].first
    fun up() { openId = tree.first { (parent, _) -> parent.folders.any { it.id == open.id } }.first.id }
    BackHandler(open.id != folder.id, ::up)
    CompositionLocalProvider(LocalBack provides if (open.id != folder.id) ::up else LocalBack.current) {
      key(open.id) { NarrowFolder(open, all, progress, { openId = it.id }, onVideo) }
    }
    return
  }
  // Next to the list of all folders there may as well be one with something in it.
  val at = if (opened >= 0) opened else tree.indexOfFirst { it.first.videos.isNotEmpty() }.coerceAtLeast(0)
  val open = tree[at].first
  // Start on the episode to watch next, not always on the first one.
  val next = open.videos.firstOrNull { all.progress(it, progress)?.isWatched != true } ?: open.videos.firstOrNull()
  val focus = rememberFocusMemory(next?.id ?: open.id)
  var selected by remember { mutableStateOf(next) }
  val movies = LocalMovies.current
  // The background follows the selected video. Its small picture is enough for that and is there anyway.
  val picture = selected?.let { rememberPicture(it, movies[it.infoKey]?.backdrop) }
  if (picture != null) SoftBackground(picture) else AmbientBackground()

  // A folder further in arrives from the right, one further out from the left.
  val shift = remember { Animatable(0f) }
  var before by remember { mutableStateOf(at) }
  LaunchedEffect(at) {
    if (before == at) return@LaunchedEffect
    shift.snapTo(if (tree[at].second >= tree[before.coerceAtMost(tree.lastIndex)].second) 70f else -70f)
    before = at
    shift.animateTo(0f, settling())
  }

  Row(Modifier.fillMaxSize()) {
    val grid = remember { FocusRequester() }
    if (tree.size > 1) Column(
      Modifier.padding(start = EdgeH - 16.dp, top = EdgeTop, bottom = EdgeBottom).width(290.dp).fillMaxHeight().panel(Panel.List, RoundedCornerShape(26.dp)).padding(12.dp)
    ) {
      Row(Modifier.padding(start = 12.dp, top = 6.dp, bottom = 10.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Icon(if (folder.isOnGoogleDrive) Icons.Cloud else Icons.Pc, null, Modifier.size(16.dp), tint = Quiet)
        Text(if (folder.isOnGoogleDrive) "Google Drive" else all.source(folder), style = Type.Note, color = Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      val current = remember { FocusRequester() }
      LazyColumn(Modifier.leavesOnly(FocusDirection.Right).focusRestorer(current), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        itemsIndexed(tree, key = { _, it -> it.first.id }) { index, (item, depth) ->
          Pressable(
            { openId = item.id }, rest = if (index == at) Panel.Button else null, lift = 1.03f, shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(46.dp).then(if (index == at) Modifier.focusRequester(current) else Modifier).remembered(focus, item.id)
              .onFocusChanged { if (it.isFocused) openId = item.id },
          ) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp + 14.dp * depth.coerceAtMost(4), end = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
              Icon(Icons.Folder, null, Modifier.size(20.dp))
              // A long name passes by where the viewer is.
              Text(item.name, Modifier.weight(1f).then(if (index == at) Modifier.basicMarquee() else Modifier), style = Type.Button, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text("${item.videoCount}", style = Type.Note)
            }
          }
        }
      }
    }
    key(open.id) {
      val columns = if (tree.size > 1) (LocalLayout.current.columns - 1).coerceAtLeast(2) else LocalLayout.current.columns
      LazyVerticalGrid(
        GridCells.Fixed(columns),
        Modifier.weight(1f).graphicsLayer { translationX = shift.value * density }.leavesOnly(FocusDirection.Left).focusRestorer(grid),
        rememberLazyGridState((open.videos.indexOfFirst { it.id == (focus.initial ?: next?.id) }.takeIf { it >= columns }?.plus(1)) ?: 0),
        contentPadding = PaddingValues(start = if (tree.size > 1) 32.dp else EdgeH, end = EdgeH, top = EdgeTop + 8.dp, bottom = EdgeBottom),
        horizontalArrangement = Arrangement.spacedBy(LocalLayout.current.gap), verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {
        item(key = "title", span = { GridItemSpan(maxLineSpan) }) { FolderTitle(open) }
        items(open.videos, key = { it.id }) {
          VideoCard(
            it, all.progress(it, progress), { onVideo(it) },
            (if (it.id == next?.id) Modifier.focusRequester(grid) else Modifier).remembered(focus, it.id).onFocusChanged { state -> if (state.hasFocus) selected = it },
            onHold = holdToDelete(it),
            note = if (it.id == next?.id && all.progress(it, progress)?.isResumable != true && open.videos.size > 1) "Watch next · ${it.details}" else null,
          )
        }
      }
    }
  }
}

@Composable
private fun FolderTitle(folder: Folder) {
  val delete = LocalDelete.current
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Column(Modifier.weight(1f).padding(bottom = 4.dp)) {
      Text(folder.name, style = Type.Title, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(breakable(folder.place), Modifier.padding(top = 2.dp), style = Type.Note, color = Quiet, maxLines = 2, overflow = TextOverflow.Ellipsis)
      if (folder.isDeletable && folder.videos.isNotEmpty()) DeleteHint("a video", Modifier.padding(top = 2.dp))
    }
    if (folder.isDeletable) RoundButton(Icons.Trash, "Delete the folder ${folder.name}", { delete(ToDelete(folder.name, folder = folder)) })
  }
}

@Composable
private fun NarrowFolder(folder: Folder, all: AllInOne, progress: Map<String, Progress>, onFolder: (Folder) -> Unit, onVideo: (Video) -> Unit) {
  val cover = remember(folder) { folder.allVideos().first() }
  val grid = rememberLazyGridState()
  Layered(behind = {
    SoftBackground(rememberPicture(cover, LocalMovies.current[cover.infoKey]?.backdrop), shade = 0.7f)
    LazyVerticalGrid(
      GridCells.Fixed(LocalLayout.current.columns), Modifier.fillMaxSize(), grid,
      contentPadding = PaddingValues(start = EdgeH, end = EdgeH, top = EdgeTop + 64.dp, bottom = EdgeBottom),
      horizontalArrangement = Arrangement.spacedBy(LocalLayout.current.gap), verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
      item(key = "title", span = { GridItemSpan(maxLineSpan) }) { FolderTitle(folder) }
      items(folder.folders, key = { it.id }) { FolderCard(it, { onFolder(it) }, onHold = holdToDelete(it)) }
      items(folder.videos, key = { it.id }) { VideoCard(it, all.progress(it, progress), { onVideo(it) }, onHold = holdToDelete(it)) }
    }
  }, Modifier.fillMaxSize()) {
    TopEdge(grid.canScrollBackward)
    BackButton(Modifier.align(Alignment.TopStart))
  }
}
