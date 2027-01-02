package com.tv.shelf.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.files.DriveRoom
import com.tv.shelf.player.files.Entry
import com.tv.shelf.player.files.Place
import com.tv.shelf.player.files.Room
import com.tv.shelf.player.files.Work
import com.tv.shelf.player.files.fileCount
import com.tv.shelf.player.gdrive.DriveStatus
import kotlinx.coroutines.delay

private const val GOOGLE = "google-drive"

/** All PCs with their drives, and Google Drive: where the file explorer begins. */
@Composable
fun FilesScreen(onDrive: (Entry) -> Unit, onGoogleDrive: () -> Unit, onAddPc: () -> Unit) {
  val explorer = LocalContext.current.app.explorer
  val places by explorer.places.collectAsStateWithLifecycle()
  val work by explorer.work.collectAsStateWithLifecycle()
  val pcs = LocalContext.current.app.library.state.collectAsStateWithLifecycle().value.pcs
  val layout = LocalLayout.current
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(lifecycle, pcs) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { explorer.findPlaces() } }
  val drives = places.flatMap { it.drives.orEmpty() }
  val focus = rememberFocusMemory(drives.firstOrNull()?.drive?.id, exists = { key -> key == GOOGLE || drives.any { it.drive.id == key } })
  val drive = LocalContext.current.app.drive
  LaunchedEffect(Unit) { drive.refreshIfStale() }
  val google by drive.status.collectAsStateWithLifecycle()

  AmbientBackground()
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(
      Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState())
        .padding(start = EdgeH, end = EdgeH, top = EdgeTop + if (layout.isNarrow) 64.dp else 0.dp, bottom = EdgeBottom),
    ) {
      Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("Files", style = Type.Page)
        if (pcs.isNotEmpty()) RoundButton(Icons.Refresh, "Look for new drives", { explorer.findPlaces(isFresh = true) })
      }
      Text(
        if (pcs.isEmpty()) "Look through the drives of your PC, and copy, move, rename or delete what is on them." else "Everything on the drives your PC shares, not only what is in Downloads.",
        Modifier.padding(top = 4.dp), style = Type.Body, color = Quiet,
      )
      if (pcs.isEmpty()) {
        val add = remember { FocusRequester() }
        FocusFirst(add)
        PillButton("Add a PC", onAddPc, Modifier.padding(top = 24.dp).focusRequester(add), Icons.Plus, isMain = true)
      }
      work?.let { WorkBar(it, Modifier.padding(top = 20.dp)) }
      places.forEach { place -> key(place.pc.id) { PlaceList(place, focus, isAlone = places.size == 1, onDrive) } }
      PanelList(Modifier.padding(top = 26.dp)) {
        Pressable(onGoogleDrive, Modifier.fillMaxWidth().heightIn(min = 72.dp).remembered(focus, GOOGLE), rowShape(0, 1), rest = Panel.List.takeIf { Look.isMaterial }, lift = 1.03f) {
          Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Icon(Icons.Cloud, null, Modifier.size(28.dp))
            Text("Google Drive", Modifier.weight(1f), style = Type.Row)
            if (google is DriveStatus.SignedOut) Text("Not connected", style = Type.Note)
            Icon(Icons.Forward, null, Modifier.size(18.dp))
          }
        }
      }
    }
    if (layout.isNarrow) BackButton(Modifier.align(Alignment.TopStart))
  }
}

@Composable
private fun PlaceList(place: Place, focus: FocusMemory, isAlone: Boolean, onDrive: (Entry) -> Unit) {
  Row(Modifier.padding(top = 26.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Icon(Icons.Pc, null, Modifier.size(22.dp), tint = Quiet)
    Text(place.pc.label, style = Type.Section)
  }
  val drives = place.drives
  when {
    place.problem != null -> Text(place.problem, Modifier.padding(top = 8.dp), style = Type.Body, color = Alarm)
    drives == null -> Waiting(Modifier.padding(top = 18.dp), dot = 8.dp)
    drives.isEmpty() -> Text("It is not sharing any drives with this account.", Modifier.padding(top = 8.dp), style = Type.Body, color = Quiet)
    else -> PanelList(Modifier.padding(top = 12.dp)) {
      drives.forEachIndexed { index, it ->
        // The first PC to answer may not be the first in the list.
        val isStart = focus.initial == null && index == 0 && isAlone
        val start = remember { FocusRequester() }
        if (isStart) FocusFirst(start)
        DriveRow(it, index, drives.size, (if (isStart) Modifier.focusRequester(start) else Modifier).remembered(focus, it.drive.id)) { onDrive(it.drive) }
      }
    }
  }
}

@Composable
private fun DriveRow(place: DriveRoom, index: Int, count: Int, modifier: Modifier, onClick: () -> Unit) {
  Pressable(onClick, modifier.fillMaxWidth().heightIn(min = 72.dp), rowShape(index, count), rest = Panel.List.takeIf { Look.isMaterial }, lift = 1.03f) {
    val ink = LocalContentColor.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
      Icon(Icons.Drive, null, Modifier.size(28.dp))
      Column(Modifier.weight(1f)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
          Text(place.drive.name, Modifier.weight(1f), style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
          place.room?.let { Text("${formatSize(it.freeBytes)} free of ${formatSize(it.totalBytes)}", style = Type.Note, maxLines = 1) }
        }
        place.room?.let { room ->
          Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(4.dp).drawBehind {
            val round = CornerRadius(size.height / 2)
            drawRoundRect(ink.copy(alpha = 0.24f), cornerRadius = round)
            drawRoundRect(ink, size = Size(size.width * room.used, size.height), cornerRadius = round)
          })
        }
      }
      Icon(Icons.Forward, null, Modifier.size(18.dp))
    }
  }
}

private val Room.used get() = if (totalBytes > 0) (1f - freeBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f

/** How far copying, moving or deleting is, and how it went. */
@Composable
fun WorkBar(work: Work, modifier: Modifier = Modifier) {
  val explorer = LocalContext.current.app.explorer
  val end = work.end
  // Good news goes away by itself.
  LaunchedEffect(end) {
    if (end == null || work.isProblem) return@LaunchedEffect
    if (end.isNotEmpty()) delay(8_000)
    explorer.dismiss()
  }
  if (end != null && end.isEmpty()) return
  Row(
    modifier.fillMaxWidth().panel(Panel.Menu, RoundedCornerShape(24.dp)).padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      if (end != null) Text(end, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Type.Button, color = if (work.isProblem) Alarm else Ink)
      else {
        val fraction = work.fraction
        val count = if (work.files > 1) " ${(work.filesDone + 1).coerceAtMost(work.files)} of ${fileCount(work.files)}" else ""
        Text(
          if (work.isStopping) "Stopping…" else "${work.task.doing}$count" + if (work.share != null) ", ${((fraction ?: 0f) * 100).toInt()}%" else if (work.bytes > 0) ", ${formatSize(work.bytesDone.coerceAtMost(work.bytes))} of ${formatSize(work.bytes)}" else "",
          style = Type.Button, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(work.current, Modifier.padding(top = 2.dp), style = Type.Note, color = Quiet, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        Box(Modifier.padding(top = 8.dp, bottom = 4.dp).fillMaxWidth().height(4.dp).background(Ink.copy(alpha = 0.24f), CircleShape).drawBehind {
          if (fraction != null) drawRoundRect(Lit, size = Size(size.width * fraction, size.height), cornerRadius = CornerRadius(size.height / 2))
        })
      }
    }
    if (end != null) RoundButton(Icons.Close, "Close this message", { explorer.dismiss() }) else PillButton("Stop", explorer::stop)
  }
}

/** Which PC and where on it. With a single PC its name would only be noise. */
@Composable
fun placeOf(entry: Entry): String {
  val pcs = LocalContext.current.app.library.state.collectAsStateWithLifecycle().value.pcs
  val pc = pcs.firstOrNull { it.id == PcShare.pcId(entry.share) }?.label?.takeIf { pcs.size > 1 }
  return listOfNotNull(pc, entry.place).joinToString(": ")
}
