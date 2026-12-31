package com.tv.shelf.player.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.isOnGoogleDrive
import com.tv.shelf.player.gdrive.DriveState
import com.tv.shelf.player.gdrive.DriveStatus

/** Everything the videos come from: each PC, Google Drive, and the way to add another PC. Also what plays them. */
@Composable
fun SettingsScreen(state: LibraryState, drive: DriveState, onPc: (PcConfig) -> Unit, onAdd: () -> Unit, onDrive: () -> Unit, player: String, onPlayer: () -> Unit) {
  val focus = rememberFocusMemory(
    state.pcs.firstOrNull()?.let { "pc|${it.id}" } ?: "add",
    // The one that was open may have been removed.
    exists = { key -> !key.startsWith("pc|") || state.pcs.any { key == "pc|${it.id}" } },
  )
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = EdgeH, vertical = EdgeV), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    item(key = "title") {
      Column(Modifier.padding(bottom = 6.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Text("Videos from all connections are shown together.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    items(state.pcs, key = { "pc|${it.id}" }) { pc ->
      val problem = state.problems[pc.id]
      val count = state.drives.filter { PcShare.pcId(it.share) == pc.id && !it.downloads.isOnGoogleDrive }.sumOf { it.downloads.videoCount }
      val status = when {
        problem != null -> problem
        state.isScanning -> "Scanning…"
        else -> listOfNotNull("Connected", videoCount(count), state.skipped[pc.id]?.let { "Skipped: ${it.joinToString()}" }).joinToString(" · ")
      }
      val address = listOfNotNull(pc.host.takeIf { pc.name.isNotBlank() }, pc.username.takeIf { it.isNotBlank() }).joinToString(" · ")
      Entry(pc.label, address, status, problem != null, { onPc(pc) }, Modifier.remembered(focus, "pc|${pc.id}"))
    }
    item(key = "add") { Entry("Add a PC", "Connect to another computer on this network", null, false, onAdd, Modifier.remembered(focus, "add")) }
    item(key = "drive") {
      val problem = (drive.status as? DriveStatus.Problem)?.message
      val status = when (drive.status) {
        DriveStatus.Loading -> "Checking…"
        DriveStatus.Ready -> "Connected · ${videoCount(drive.drive?.downloads?.videoCount ?: 0)}"
        is DriveStatus.SignedOut -> "Not connected"
        is DriveStatus.Problem -> problem
      }
      Entry("Google Drive", "Videos from the Google account on this device", status, problem != null, onDrive, Modifier.remembered(focus, "drive"))
    }
    item(key = "player") { Entry("Video player", "What opens when you play something", player, false, onPlayer, Modifier.remembered(focus, "player")) }
  }
}

@Composable
internal fun Entry(title: String, details: String, status: String?, isProblem: Boolean, onClick: () -> Unit, modifier: Modifier) {
  val shape = RoundedCornerShape(10.dp)
  Card(
    onClick = onClick,
    modifier = modifier.widthIn(max = 640.dp).fillMaxWidth(),
    shape = CardDefaults.shape(shape),
    colors = CardDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    scale = CardDefaults.scale(focusedScale = 1.02f),
    border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), shape = shape)),
  ) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
      if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (status != null) {
        val color: Color = if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        Text(status, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 3, overflow = TextOverflow.Ellipsis)
      }
    }
  }
}
