package com.tv.shelf.player.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.R
import com.tv.shelf.player.player.OtherPlayer
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val BUILT_IN = "built-in"
private const val BUILT_IN_NOTE = "Built in. Goes on to the next episode by itself."

/** The built-in player and all others on this device, to choose the usual one. [onPick] gets null for the built-in one. */
@Composable
fun PlayersScreen(title: String, subtitle: String, players: List<OtherPlayer>, selected: OtherPlayer?, onPick: (OtherPlayer?) -> Unit) {
  val focus = rememberFocusMemory(keyOf(selected))
  val isNarrow = LocalLayout.current.isNarrow
  AmbientBackground()
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(
      Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState())
        .padding(start = EdgeH, end = EdgeH, top = EdgeTop + if (isNarrow) 64.dp else 0.dp, bottom = EdgeBottom),
    ) {
      Text(title, style = Type.Page)
      Text(subtitle, Modifier.padding(top = 4.dp, bottom = 20.dp), style = Type.Body, color = Quiet)
      val order = listOf(null) + players
      PanelList { order.forEachIndexed { index, player -> key(keyOf(player)) { PlayerRow(player, player == selected, rowShape(index, order.size), Modifier.remembered(focus, keyOf(player))) { onPick(player) } } } }
      if (players.isEmpty()) NoOthers(Modifier.padding(top = 18.dp))
    }
    if (isNarrow) BackButton(Modifier.align(Alignment.TopStart))
  }
}

/**
 * Asks over the page which player to open [name] with this time. Null in [order] is the built-in one, as for [onPick].
 * The first [often] of them are the ones picked most, which get a group of their own. The remote control begins at the first.
 * If there are several [copies] of it, [copy] is the one that will be played, and [onCopy] chooses another.
 */
@Composable
fun PlayWithDialog(
  name: String, usual: OtherPlayer?, order: List<OtherPlayer?>, often: Int, copies: List<String>, copy: Int, onCopy: (Int) -> Unit, onClose: () -> Unit, onPick: (OtherPlayer?) -> Unit,
) = Question(Icons.OtherApp, "Play with", onClose) {
  val first = remember { FocusRequester() }
  FocusFirst(first)
  Text(name, Modifier.padding(top = 8.dp), style = Type.Row, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
  if (copies.size > 1) Segments(copies, copy, onCopy, Modifier.padding(top = 16.dp))
  val groups = if (often == 0) listOf(null to order) else listOf("Most used" to order.take(often), "Other players" to order.drop(often))
  StaysInside { Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
    groups.forEachIndexed { number, (title, group) ->
      if (title != null) Text(title, Modifier.padding(start = 14.dp, top = if (number == 0) 0.dp else 14.dp, bottom = 6.dp), style = Type.Note, color = Quiet)
      group.forEachIndexed { index, player ->
        PlayerRow(player, player == usual, RoundedCornerShape(16.dp), if (number == 0 && index == 0) Modifier.focusRequester(first) else Modifier, isPlain = true) { onPick(player) }
      }
    }
  } }
}

private fun keyOf(player: OtherPlayer?) = player?.packageName ?: BUILT_IN

/** If it [isPlain], it lies on something that is a surface already. */
@Composable
private fun PlayerRow(player: OtherPlayer?, isUsual: Boolean, shape: CornerBasedShape, modifier: Modifier, isPlain: Boolean = false, onClick: () -> Unit) {
  Pressable(onClick, modifier.fillMaxWidth().heightIn(min = if (isPlain) 60.dp else 72.dp), shape, rest = Panel.List.takeIf { Look.isMaterial && !isPlain }, lift = 1.02f) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (isPlain) 8.dp else 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
      PlayerIcon(player, if (isPlain) 38.dp else 44.dp)
      Column(Modifier.weight(1f)) {
        Text(player?.label ?: APP_NAME, style = Type.Row)
        val note = if (player == null) BUILT_IN_NOTE else player.note
        if (note.isNotEmpty()) Text(note, Modifier.padding(top = 3.dp), style = Type.Note)
      }
      if (isUsual) Icon(Icons.Check, "Your usual player", Modifier.size(22.dp))
    }
  }
}

@Composable
private fun NoOthers(modifier: Modifier = Modifier) =
  Text("No other video player is installed on this device. VLC and MX Player are two that work.", modifier, style = Type.Body, color = Quiet)

/** Loaded once. They come out of the other apps, which takes a TV a moment for each. */
private val playerIcons = ConcurrentHashMap<String, ImageBitmap>()

/** The icon of the player's app, as on the device's home screen. Null stands for the built-in one. */
@Composable
fun PlayerIcon(player: OtherPlayer?, size: Dp) {
  val context = LocalContext.current
  val name = player?.packageName ?: BUILT_IN
  var hasFailed by remember(name) { mutableStateOf(false) }
  val icon by produceState(playerIcons[name], name) {
    if (value != null) return@produceState
    value = withContext(Dispatchers.IO) {
      runCatching {
        val drawable = if (player == null) context.getDrawable(R.mipmap.ic_launcher) else context.packageManager.getApplicationIcon(player.packageName)
        drawable?.toBitmap(192, 192)?.asImageBitmap()
      }.getOrNull()
    }?.also { playerIcons[name] = it }
    hasFailed = value == null
  }
  val shown = icon
  // The room for it is there from the start, so nothing moves when it comes.
  Box(Modifier.size(size), contentAlignment = Alignment.Center) {
    if (shown != null) Image(shown, null, Modifier.fillMaxSize()) else if (hasFailed) Icon(Icons.Film, null, Modifier.size(size * 0.7f))
  }
}
