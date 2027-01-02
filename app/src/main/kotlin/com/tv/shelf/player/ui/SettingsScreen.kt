package com.tv.shelf.player.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.tv.shelf.player.account.Account
import com.tv.shelf.player.account.AccountState
import com.tv.shelf.player.account.SyncStatus
import com.tv.shelf.player.app
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.gdrive.DriveStatus

/** One line of the settings. [short] stands in the list, [status] and [about] say it in full. */
private class Setting(
  val key: String, val icon: ImageVector, val name: String,
  val short: String, val status: String, val about: String,
  val isProblem: Boolean = false,
  /** Changes right here instead of opening something. */
  val isSwitch: Boolean = false,
  /** Whose picture to show instead of the [icon]. */
  val viewer: AccountState.SignedIn? = null, val onClick: () -> Unit,
)

/** Who is signed in, and everything the videos come from: each PC, Google Drive, and the way to add another PC. Also what plays them. */
@Composable
fun SettingsScreen(state: LibraryState, drive: DriveStatus, onPc: (PcConfig) -> Unit, onAdd: () -> Unit, onDrive: () -> Unit, player: String, onPlayer: () -> Unit, onAccount: () -> Unit) {
  val focus = rememberFocusMemory(
    if (LocalContext.current.app.account.isAvailable) "account" else state.pcs.firstOrNull()?.let { "pc|${it.id}" } ?: "add",
    // The one that was open may have been removed.
    exists = { key -> !key.startsWith("pc|") || state.pcs.any { key == "pc|${it.id}" } },
  )
  val pcs = state.pcs.map { pc ->
    val problem = state.problems[pc.id]
    val count = state.drives.filter { PcShare.pcId(it.share) == pc.id }.sumOf { it.root.videoCount }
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
  val app = LocalContext.current.app
  LaunchedEffect(Unit) { app.drive.refreshIfStale() }
  val driveProblem = (drive as? DriveStatus.Problem)?.message
  val google = Setting(
    "drive", Icons.Cloud, "Google Drive",
    when (drive) {
      DriveStatus.Loading -> "Checking…"
      DriveStatus.Ready -> "Connected"
      is DriveStatus.SignedOut -> "Not connected"
      is DriveStatus.Problem -> "Not working"
    },
    when (drive) {
      DriveStatus.Loading -> "Checking…"
      DriveStatus.Ready -> "Connected"
      is DriveStatus.SignedOut -> "Not connected"
      is DriveStatus.Problem -> driveProblem.orEmpty()
    },
    "Open it folder by folder, here or in Files. The app can read your files, never change them.", driveProblem != null, onClick = onDrive,
  )
  val playing = Setting("player", Icons.Film, "Video player", player, if (player == APP_NAME) "$player, built in" else player, "What opens when you play something. Other players on this device work too.", onClick = onPlayer)
  val viewer = if (app.account.isAvailable) accountSetting(app.account, onAccount) else null
  val look = app.look
  val context = LocalContext.current
  val isGlass = rememberCanFrost()
  // Anywhere else the device itself says whether it is fast enough for glass.
  val canChooseSolid = LookChoice.canBlur && context.isTv
  val hasGlass = isGlass || canChooseSolid
  val name = if (look.isMaterial) "Material" else if (!isGlass) "Solid panels" else if (look.isLiquid) "Liquid glass" else "Frosted glass"
  var isThemeOpen by remember { mutableStateOf(false) }
  var themePlace by remember { mutableStateOf(Rect.Zero) }
  val theme = Setting(
    "theme", Icons.Look, "Preferred theme", name, name,
    if (look.isMaterial) "Warm colors, and shapes that change with the selection."
    else if (isGlass) "Panels of glass over the picture of a film." + if (canChooseSolid) " If moving around feels slow, choose solid panels." else "" else "Dark panels over the picture of a film. Nothing shows through them, which is the fastest.",
  ) { isThemeOpen = !isThemeOpen }
  val others = listOf(playing, theme)
  val settings = listOfNotNull(viewer) + pcs + google + add + others
  var selected by remember { mutableStateOf(focus.initial) }
  // The other design is made of other parts, and the selection would be lost with the old ones.
  val requesters = remember(settings.map { it.key }) { settings.associate { it.key to FocusRequester() } }
  val needsFocus = rememberNeedsFocus()
  var shownDesign by remember { mutableStateOf(look.isMaterial) }
  LaunchedEffect(look.isMaterial) {
    if (shownDesign == look.isMaterial) return@LaunchedEffect
    shownDesign = look.isMaterial
    withFrameNanos {}
    if (needsFocus()) requesters["theme"]?.requestFocus()
  }
  val shown = settings.firstOrNull { it.key == selected } ?: settings.first()

  @Composable
  fun Row(setting: Setting, index: Int, count: Int) = SettingRow(setting, rowShape(index, count), Modifier.focusRequester(requesters.getValue(setting.key)).then(if (setting.key == "theme") Modifier.onGloballyPositioned { themePlace = it.boundsInRoot() } else Modifier).remembered(focus, setting.key).onFocusChanged { if (it.hasFocus) selected = setting.key }, isFull = !LocalLayout.current.isTv)

  @Composable
  fun Lists(modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
    if (viewer != null) PanelList { Row(viewer, 0, 1) }
    PanelList { (pcs + google + add).let { all -> all.forEachIndexed { index, it -> Row(it, index, all.size) } } }
    PanelList { others.forEachIndexed { index, it -> Row(it, index, others.size) } }
  }

  @Composable
  fun Themes() {
    fun pick(isMaterial: Boolean = false, isLiquid: Boolean = look.isLiquid, isSolid: Boolean = look.isSolid) {
      isThemeOpen = false
      look.isLiquid = isLiquid
      look.isSolid = isSolid
      look.isMaterial = isMaterial
    }
    Menu(
      isThemeOpen, themePlace, "Preferred theme",
      listOfNotNull(
        Choice("Frosted glass", "Blurs what is behind it", name == "Frosted glass") { pick(isLiquid = false, isSolid = false) }.takeIf { hasGlass },
        Choice("Liquid glass", "Clearer, with bright edges", name == "Liquid glass") { pick(isLiquid = true, isSolid = false) }.takeIf { hasGlass },
        Choice("Solid panels", "The fastest", name == "Solid panels") { pick(isSolid = canChooseSolid) }.takeIf { canChooseSolid || !hasGlass },
        Choice("Material", "Warm colors, changing shapes", name == "Material") { pick(isMaterial = true) },
      ),
      onClose = { isThemeOpen = false }, requesters.getValue("theme"),
      // It lies over other words, which must not show through.
      panel = Panel.OverFilm,
    )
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
    Themes()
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
          if (setting.viewer != null) ViewerPicture(setting.viewer, 76.dp) else Icon(setting.icon, null, Modifier.offset(x = (-9).dp).size(76.dp))
          Text(setting.name, Modifier.padding(top = 14.dp), style = Type.Title, maxLines = 2, overflow = TextOverflow.Ellipsis)
          Text(setting.status, Modifier.padding(top = 6.dp), style = Type.Button, color = if (setting.isProblem) Alarm else Ink, maxLines = 5, overflow = TextOverflow.Ellipsis)
          Text(setting.about, Modifier.padding(top = 10.dp), style = Type.Body, color = Ink.copy(alpha = 0.84f))
        }
      }
    }
    Lists(Modifier.weight(0.58f).widthIn(max = 640.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = EdgeTop + 6.dp, bottom = EdgeBottom, start = 10.dp, end = 10.dp))
  }
  Themes()
}

@Composable
private fun accountSetting(account: Account, onClick: () -> Unit): Setting {
  val state by account.state.collectAsStateWithLifecycle()
  val sync by account.syncStatus.collectAsStateWithLifecycle()
  val about = "Your settings, PCs, torrents to watch later and where you stopped are the same on every device with this account."
  val viewer = state as? AccountState.SignedIn ?: return Setting("account", Icons.User, "Your account", "Signed out", "Signed out", "Sign in with Google. $about", onClick = onClick)
  val problem = (sync as? SyncStatus.Problem)?.message
  return Setting(
    "account", Icons.User, viewer.label, if (problem != null) "Not working" else "Signed in", problem ?: viewer.email,
    "$about Open it to sign out.", problem != null, viewer = viewer, onClick = onClick,
  )
}

@Composable
fun PanelList(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
  if (Look.isMaterial) Column(modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), content = content)
  else StaysInside { Column(modifier.fillMaxWidth().panel(Panel.List, RoundedCornerShape(26.dp)).padding(6.dp), content = content) }

@Composable
private fun SettingRow(setting: Setting, shape: CornerBasedShape, modifier: Modifier, isFull: Boolean) {
  Pressable(setting.onClick, modifier.fillMaxWidth().heightIn(min = 66.dp), shape, rest = Panel.List.takeIf { Look.isMaterial }, lift = 1.03f) {
    val ink = LocalContentColor.current
    val alarm = if (setting.isProblem && ink == Ink) Alarm else ink
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
      if (setting.viewer != null) ViewerPicture(setting.viewer, 44.dp)
      else if (Look.isMaterial) Box(Modifier.size(44.dp).background(Panel.Button.warm, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) { Icon(setting.icon, null, Modifier.size(24.dp)) }
      else Icon(setting.icon, null, Modifier.size(26.dp))
      if (isFull) Column(Modifier.weight(1f)) {
        Text(setting.name, style = Type.Row)
        Text(setting.status, Modifier.padding(top = 5.dp), style = Type.Note, color = if (ink != Ink) ink else if (setting.isProblem) Alarm else Quiet)
      } else {
        Text(setting.name, Modifier.weight(1f), style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (Look.isMaterial && setting.short.isNotEmpty()) Text(
          setting.short, Modifier.background(if (setting.isProblem) Warm.Bad else Panel.Button.warm, CircleShape).padding(horizontal = 14.dp, vertical = 6.dp), style = Type.Meta, color = if (setting.isProblem) Warm.OnBad else Ink, maxLines = 1,
        ) else Text(setting.short, style = Type.Button, color = alarm, maxLines = 1)
      }
      if (!setting.isSwitch) Icon(Icons.Forward, null, Modifier.size(18.dp))
    }
  }
}
