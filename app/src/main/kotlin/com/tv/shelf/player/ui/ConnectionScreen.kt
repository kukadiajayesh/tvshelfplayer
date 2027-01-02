package com.tv.shelf.player.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcPlace
import kotlinx.coroutines.launch

/** What to fill in, and the help for it. */
private enum class Ask(val label: String, val hint: String, val title: String, val help: String) {
  Host("IP address", "Such as 192.168.1.20", "Find the IP address", "On the PC, open Command Prompt, type ipconfig and read the line “IPv4 Address”."),
  Username("Username", "Windows name or email", "The account on that PC", "The name you sign in to Windows with. For a Microsoft account, use its email address."),
  Password("Password", "", "Its password", "Use the password of that account. A Windows PIN does not work over the network."),
  Shares("Share names", "Optional, with commas", "Share a drive", "On the PC, right-click the drive, then Properties, Sharing, Advanced Sharing. Tick “Share this folder”. Leave this empty to use every shared drive."),
  Name("Name", "Optional", "A name you will recognise", "Shown next to its films, such as Study PC."),
  Folders("Video folders", "", "Where your videos are", "Choose the folders to look in. Without any, the app looks through all drives, which takes longer."),
}

/** Asks for a PC's address and account, and only saves them once they work. [onRemove] and [onFolders] are missing for a new PC. */
@Composable
fun ConnectionScreen(current: PcConfig, connect: suspend (PcConfig) -> String?, onRemove: (suspend () -> Unit)?, onFolders: (() -> Unit)?, onDone: () -> Unit) {
  var name by rememberSaveable { mutableStateOf(current.name) }
  var host by rememberSaveable { mutableStateOf(current.host) }
  var username by rememberSaveable { mutableStateOf(current.username) }
  // Not saved with the others: that would put it, readable, into the system's memory of this app.
  var password by remember { mutableStateOf(current.password) }
  var shares by rememberSaveable { mutableStateOf(current.shares) }
  var isConnecting by remember { mutableStateOf(false) }
  var isSureToRemove by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }
  /** The field the help is about. */
  var asked by rememberSaveable { mutableIntStateOf(0) }
  val scope = rememberCoroutineScope()
  val first = remember { FocusRequester() }
  val layout = LocalLayout.current
  FocusFirst(first)

  /** Then goes on to [next]. */
  fun submit(next: () -> Unit = onDone) {
    if (isConnecting) return
    if (host.isBlank()) {
      error = "Enter the PC's IP address."
      if (layout.isTv) first.requestFocus()
      return
    }
    isConnecting = true
    error = null
    scope.launch {
      error = connect(current.copy(host = host.trim(), username = username.trim(), password = password, shares = shares.trim(), name = name.trim()))
      isConnecting = false
      if (error == null) next()
    }
  }

  @Composable
  fun Line(ask: Ask, value: String, keyboardType: KeyboardType = KeyboardType.Text, imeAction: ImeAction = ImeAction.Next, onChange: (String) -> Unit) {
    Field(
      ask.label, value, onChange, hint = ask.hint, keyboardType = keyboardType, imeAction = imeAction,
      modifier = Modifier.zIndex(if (asked == ask.ordinal) 1f else 0f).then(if (ask == Ask.Host) Modifier.focusRequester(first) else Modifier).onFocusChanged { if (it.hasFocus) asked = ask.ordinal },
    ) { isFocused, text ->
      val scale by animateFloatAsState(if (isFocused && !layout.isNarrow && !LocalStaysInside.current) 1.035f else 1f, settling(), label = "scale")
      val shape = rowShape(ask.ordinal, Ask.entries.size - if (onFolders == null) 1 else 0)
      val ink = fieldInk(isFocused)
      val row = Modifier.fillMaxWidth().graphicsLayer {
        scaleX = scale
        scaleY = scale
        shadowElevation = if (isFocused && !Look.isMaterial) 14.dp.toPx() else 0f
        this.shape = shape
      }.fieldFrame(isFocused, shape, if (Look.isMaterial) Panel.List.warm else Color.Transparent).padding(horizontal = 20.dp)
      if (layout.isNarrow) Column(row.padding(vertical = 10.dp)) {
        Text(ask.label, style = Type.Note, color = ink.copy(alpha = 0.76f))
        text()
      } else Row(row.height(58.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Text(ask.label, Modifier.width(118.dp), style = Type.Button, color = ink)
        text()
      }
    }
  }

  @Composable
  fun Form(modifier: Modifier) {
    Column(modifier) {
      Text(if (onRemove == null) "Add a PC" else current.label, style = Type.fitting(current.label, Type.Page), maxLines = 1)
      PanelList(Modifier.padding(top = 18.dp)) {
        Line(Ask.Host, host, KeyboardType.Uri) { host = it }
        Line(Ask.Username, username) { username = it }
        Line(Ask.Password, password, KeyboardType.Password) { password = it }
        Line(Ask.Shares, shares) { shares = it }
        Line(Ask.Name, name, imeAction = ImeAction.Done) { name = it }
        if (onFolders != null) Pressable(
          {
            // They are those of the PC as it is saved, and what was typed would be lost.
            val isSaved = host.trim() == current.host && username.trim() == current.username && password == current.password && shares.trim() == current.shares && name.trim() == current.name
            if (isSaved) onFolders() else submit(onFolders)
          },
          Modifier.fillMaxWidth().heightIn(min = 58.dp).onFocusChanged { if (it.hasFocus) asked = Ask.Folders.ordinal }, rowShape(Ask.Folders.ordinal, Ask.entries.size),
          rest = Panel.List.takeIf { Look.isMaterial }, lift = 1.035f,
        ) {
          Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Text(Ask.Folders.label, Modifier.width(118.dp), style = Type.Button)
            Text(current.places.joinToString(transform = PcPlace::label).ifEmpty { "All drives" }, Modifier.weight(1f), style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Forward, null, Modifier.size(18.dp))
          }
        }
      }
      Row(Modifier.padding(top = 22.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        PillButton(if (isConnecting) "Connecting…" else "Connect", { submit() }, isMain = true, height = 50.dp)
        if (onRemove != null) PillButton(if (isSureToRemove) "Press again to remove" else "Remove", {
          if (!isSureToRemove) isSureToRemove = true
          else if (!isConnecting) scope.launch {
            isConnecting = true
            onRemove()
            onDone()
          }
        }, height = 50.dp)
        // Beside the buttons: below them it could end up outside the visible part of the picture.
        if (!layout.isNarrow) Problem(error, Modifier.weight(1f))
      }
      if (layout.isNarrow) Problem(error, Modifier.padding(top = 16.dp))
    }
  }

  @Composable
  fun Help(modifier: Modifier) {
    val ask = Ask.entries[asked]
    Column(modifier.panel(Panel.Menu, RoundedCornerShape(26.dp)).padding(horizontal = 24.dp, vertical = 22.dp)) {
      Text(ask.title, style = Type.Section.copy(fontWeight = FontWeight.Bold))
      Text(ask.help, Modifier.padding(top = 8.dp), style = Type.Body, color = Ink.copy(alpha = 0.92f))
      if (ask == Ask.Host) Column(Modifier.padding(top = 16.dp).fillMaxWidth().background(Night, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 12.dp)) {
        val mono = Type.Note.copy(fontFamily = FontFamily.Monospace, fontSize = Type.Note.fontSize * 0.92f)
        Text("C:\\> ipconfig", Modifier.padding(horizontal = 6.dp), style = mono, color = Quiet, maxLines = 1)
        Text("Subnet Mask    255.255.255.0", Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = mono, color = Quiet, maxLines = 1)
        Text("IPv4 Address   192.168.1.20", Modifier.background(Lit, RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 2.dp), style = mono.copy(fontWeight = FontWeight.Bold), color = OnLit, maxLines = 1)
      }
    }
  }

  @Composable
  fun Where(modifier: Modifier) = Text(if (onFolders == null) "The app looks for videos on all drives the PC shares. Once it is connected, you can choose folders instead." else "Under Video folders you choose where the app looks for videos.", modifier, style = Type.Note, color = Quiet)

  AmbientBackground(shade = 0.66f)
  Box(Modifier.fillMaxSize().imePadding()) {
    val page = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    if (layout.isNarrow) {
      Column(page.padding(start = EdgeH, end = EdgeH, top = EdgeTop + 60.dp, bottom = EdgeBottom)) {
        Form(Modifier)
        Help(Modifier.padding(top = 28.dp))
        Where(Modifier.padding(top = 16.dp))
      }
      BackButton()
    } else {
      Row(page.padding(start = EdgeH, end = EdgeH, top = EdgeTop, bottom = EdgeBottom), Arrangement.spacedBy(40.dp)) {
        Form(Modifier.weight(1f).widthIn(max = 560.dp))
        // The help goes along with the field it explains.
        val down by animateDpAsState(58.dp * asked * 0.85f, settling(), label = "help")
        Box(Modifier.weight(0.66f).height(474.dp)) {
          Help(Modifier.offset { IntOffset(0, (62.dp + down).roundToPx()) })
          Where(Modifier.align(Alignment.BottomStart).graphicsLayer { alpha = if (asked < 3) 1f else 0f })
        }
      }
    }
  }
}

@Composable
private fun Problem(text: String?, modifier: Modifier) {
  if (text != null) Text(text, modifier, style = Type.Note.copy(fontWeight = FontWeight.SemiBold), color = Alarm)
}
