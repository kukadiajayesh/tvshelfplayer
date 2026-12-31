package com.tv.shelf.player.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.isOnGoogleDrive
import com.tv.shelf.player.gdrive.DriveState
import com.tv.shelf.player.gdrive.DriveStatus

/** One line of the settings. [short] stands in the list, [status] and [about] say it in full. */
private class Setting(
  val key: String, val icon: ImageVector, val name: String,
  val short: String, val status: String, val about: String,
  val isProblem: Boolean = false,
  /** Changes right here instead of opening something. */
  val isSwitch: Boolean = false, val onClick: () -> Unit,
)

/** Everything the videos come from: each PC, Google Drive, and the way to add another PC. Also what plays them. */
@Composable
fun SettingsScreen(state: LibraryState, drive: DriveState, onPc: (PcConfig) -> Unit, onAdd: () -> Unit, onDrive: () -> Unit, player: String, onPlayer: () -> Unit) {
  val focus = rememberFocusMemory(
    state.pcs.firstOrNull()?.let { "pc|${it.id}" } ?: "add",
    // The one that was open may have been removed.
    exists = { key -> !key.startsWith("pc|") || state.pcs.any { key == "pc|${it.id}" } },
  )
  val pcs = state.pcs.map { pc ->
    val problem = state.problems[pc.id]
    val count = state.drives.filter { PcShare.pcId(it.share) == pc.id && !it.downloads.isOnGoogleDrive }.sumOf { it.downloads.videoCount }
    val skipped = state.skipped[pc.id]?.let { "Skipped: ${it.joinToString()}." }
    val address = "At ${pc.host}" + if (pc.username.isNotBlank()) ", signed in as ${pc.username}." else "."
    Setting(
      "pc|${pc.id}", Icons.Pc, pc.label,
      if (problem != null) "Not connected" else if (state.isScanning) "Looking…" else videoCount(count),
      problem ?: if (state.isScanning) "Looking for videos…" else "Connected, ${videoCount(count)}",
      listOfNotNull(skipped, address, "Open it to change the account or to remove this PC.").joinToString(" "), problem != null,
    ) { onPc(pc) }
  }
  val add = Setting("add", Icons.Plus, "Add a PC", "", "Another computer on this network", "You need its IP address and the account you sign in to Windows with.", onClick = onAdd)
  val driveProblem = (drive.status as? DriveStatus.Problem)?.message
  val driveCount = videoCount(drive.drive?.downloads?.videoCount ?: 0)
  val google = Setting(
    "drive", Icons.Cloud, "Google Drive",
    when (drive.status) {
      DriveStatus.Loading -> "Checking…"
      DriveStatus.Ready -> driveCount
      is DriveStatus.SignedOut -> "Not connected"
      is DriveStatus.Problem -> "Not working"
    },
    when (drive.status) {
      DriveStatus.Loading -> "Checking…"
      DriveStatus.Ready -> "Connected, $driveCount"
      is DriveStatus.SignedOut -> "Not connected"
      is DriveStatus.Problem -> driveProblem.orEmpty()
    },
    "Uses the Google account on this device. The app can read your files, never change them.", driveProblem != null, onClick = onDrive,
  )
  val playing = Setting("player", Icons.Film, "Video player", player, if (player == APP_NAME) "$player, built in" else player, "What opens when you play something. Other players on this device work too.", onClick = onPlayer)
  val glass = LocalContext.current.app.glass
  val isForced = glass.isForced
  val frost = Setting(
    "glass", Icons.Glass, "Frosted glass", if (isForced) "Always on" else "Automatic",
    if (isForced) "Always on" else if (LocalCanFrost.current) "Automatic, on for this device" else "Automatic, off for this device",
    if (isForced) "Panels blur what is behind them. If moving around feels slow, switch back to automatic." else "Automatic follows what this device recommends. Switch it to always on to have frosted glass anyway. That can be slower.",
    isSwitch = true,
  ) { glass.isForced = !isForced }
  val others = listOfNotNull(playing, frost.takeIf { GlassChoice.isPossible })
  val settings = pcs + google + add + others
  var selected by remember { mutableStateOf(focus.initial) }
  val shown = settings.firstOrNull { it.key == selected } ?: settings.first()

  @Composable
  fun Row(setting: Setting) = SettingRow(setting, Modifier.remembered(focus, setting.key).onFocusChanged { if (it.hasFocus) selected = setting.key }, isFull = !LocalLayout.current.isTv)

  @Composable
  fun Lists(modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
    PanelList { (pcs + google + add).forEach { Row(it) } }
    PanelList { others.forEach { Row(it) } }
  }

  AmbientBackground()
  if (LocalLayout.current.isNarrow) {
    val scroll = rememberScrollState()
    Layered(behind = {
      Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = EdgeH, end = EdgeH, top = EdgeTop + 64.dp, bottom = EdgeBottom)) {
        Text("Settings", Modifier.padding(bottom = 16.dp), style = Type.Page)
        Lists(Modifier)
      }
    }, Modifier.fillMaxSize()) {
      TopEdge(scroll.canScrollBackward)
      BackButton(Modifier.align(Alignment.TopStart))
    }
    return
  }
  Row(Modifier.fillMaxSize().padding(horizontal = EdgeH), Arrangement.spacedBy(48.dp)) {
    Column(Modifier.weight(0.42f).fillMaxHeight().padding(top = EdgeTop, bottom = EdgeBottom)) {
      Text("Settings", style = Type.Page)
      // With a finger nothing is selected that this could be about.
      if (LocalLayout.current.isTv) AnimatedContent(
        shown.key, Modifier.padding(top = 56.dp),
        // Comes from where the selection is going.
        transitionSpec = {
          val down = settings.indexOfFirst { it.key == targetState } > settings.indexOfFirst { it.key == initialState }
          (fadeIn(tween(220)) + slideInVertically(settling()) { if (down) 48 else -48 }) togetherWith fadeOut(tween(120))
        }, label = "setting",
      ) { key ->
        val setting = settings.firstOrNull { it.key == key } ?: return@AnimatedContent
        Column {
          Icon(setting.icon, null, Modifier.offset(x = (-9).dp).size(76.dp))
          Text(setting.name, Modifier.padding(top = 14.dp), style = Type.Title, maxLines = 2, overflow = TextOverflow.Ellipsis)
          Text(setting.status, Modifier.padding(top = 6.dp), style = Type.Button, color = if (setting.isProblem) Alarm else Color.White, maxLines = 5, overflow = TextOverflow.Ellipsis)
          Text(setting.about, Modifier.padding(top = 10.dp), style = Type.Body, color = Color.White.copy(alpha = 0.84f))
        }
      }
    }
    Lists(Modifier.weight(0.58f).widthIn(max = 640.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = EdgeTop + 6.dp, bottom = EdgeBottom, start = 10.dp, end = 10.dp))
  }
}

@Composable
fun PanelList(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
  Column(modifier.fillMaxWidth().panel(Panel.List, RoundedCornerShape(26.dp)).padding(6.dp), content = content)

@Composable
private fun SettingRow(setting: Setting, modifier: Modifier, isFull: Boolean) {
  Pressable(setting.onClick, modifier.fillMaxWidth().heightIn(min = 66.dp), RoundedCornerShape(20.dp), rest = null, lift = 1.03f) {
    val ink = LocalContentColor.current
    val alarm = if (setting.isProblem && ink == Color.White) Alarm else ink
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
      Icon(setting.icon, null, Modifier.size(26.dp))
      if (isFull) Column(Modifier.weight(1f)) {
        Text(setting.name, style = Type.Row)
        Text(setting.status, Modifier.padding(top = 5.dp), style = Type.Note, color = if (ink != Color.White) ink else if (setting.isProblem) Alarm else Quiet)
      } else {
        Text(setting.name, Modifier.weight(1f), style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(setting.short, style = Type.Button, color = alarm, maxLines = 1)
      }
      if (!setting.isSwitch) Icon(Icons.Forward, null, Modifier.size(18.dp))
    }
  }
}
