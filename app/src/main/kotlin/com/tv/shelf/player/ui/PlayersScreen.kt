package com.tv.shelf.player.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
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

private const val BUILT_IN = "built-in"
private const val BUILT_IN_NOTE = "Built in. Goes on to the next episode by itself."

/** The built-in player and all others on this device. [onPick] gets null for the built-in one. */
@Composable
fun PlayersScreen(title: String, subtitle: String, players: List<OtherPlayer>, selected: OtherPlayer?, onPick: (OtherPlayer?) -> Unit) {
  val focus = rememberFocusMemory(selected?.packageName ?: BUILT_IN, exists = { key -> key == BUILT_IN || players.any { it.packageName == key } })
  val all = listOf<OtherPlayer?>(null) + players
  var current by remember { mutableStateOf(selected) }
  AmbientBackground()
  if (LocalLayout.current.isNarrow || LocalLayout.current.isLow) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = EdgeH, end = EdgeH, top = EdgeTop + if (LocalLayout.current.isNarrow) 64.dp else 0.dp, bottom = EdgeBottom)) {
      Text(title, style = Type.Page)
      Text(subtitle, Modifier.padding(top = 4.dp, bottom = 20.dp), style = Type.Body, color = Quiet)
      PanelList {
        all.forEachIndexed { index, player ->
          Pressable({ onPick(player) }, Modifier.fillMaxWidth().heightIn(min = 72.dp), rowShape(index, all.size), rest = Panel.List.takeIf { Look.isMaterial }, lift = 1.02f) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
              Logo(player, 44.dp)
              Column(Modifier.weight(1f)) {
                Text(player?.label ?: APP_NAME, style = Type.Row)
                val note = if (player == null) BUILT_IN_NOTE else player.note
                if (note.isNotEmpty()) Text(note, Modifier.padding(top = 5.dp), style = Type.Note)
              }
              if (player == selected) Icon(Icons.Check, "Your usual player", Modifier.size(22.dp))
            }
          }
        }
      }
      if (players.isEmpty()) NoOthers(Modifier.padding(top = 18.dp))
    }
    if (LocalLayout.current.isNarrow) BackButton()
    return
  }
  Column(Modifier.fillMaxSize().padding(top = EdgeTop, bottom = EdgeBottom), horizontalAlignment = Alignment.CenterHorizontally) {
    Column(Modifier.weight(0.8f).padding(horizontal = EdgeH), Arrangement.Center, Alignment.CenterHorizontally) {
      Text(title, style = Type.Hero)
      Text(subtitle, Modifier.padding(top = 8.dp).widthIn(max = 600.dp), style = Type.balanced(Type.Lead), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    // In the middle as long as they fit there.
    LazyRow(Modifier.fillMaxWidth(), rememberLazyListState(all.indexOf(selected).coerceAtLeast(0)), contentPadding = PaddingValues(horizontal = EdgeH, vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally)) {
      items(all, key = { it?.packageName ?: BUILT_IN }) { player ->
        Column(Modifier.width(216.dp), horizontalAlignment = Alignment.CenterHorizontally) {
          Pressable(
            { onPick(player) }, Modifier.size(216.dp, 140.dp).remembered(focus, player?.packageName ?: BUILT_IN).onFocusChanged { if (it.isFocused) current = player },
            RoundedCornerShape(26.dp), Panel.Card, lift = 1.1f, label = listOfNotNull(player?.label ?: APP_NAME, "your usual player".takeIf { player == selected }).joinToString(),
          ) { Logo(player, 72.dp) }
          Text(player?.label ?: APP_NAME, Modifier.padding(top = 20.dp), style = Type.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Row(Modifier.padding(top = 4.dp).graphicsLayer { alpha = if (player == selected) 1f else 0f }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(Icons.Check, null, Modifier.size(17.dp))
            Text("Your usual player", style = Type.Meta)
          }
        }
      }
    }
    Box(Modifier.weight(0.5f).padding(horizontal = EdgeH), contentAlignment = Alignment.Center) {
      if (players.isEmpty()) NoOthers() else Text(if (current == null) BUILT_IN_NOTE else current?.note.orEmpty(), Modifier.widthIn(max = 620.dp), style = Type.Body, color = Quiet, textAlign = TextAlign.Center)
    }
  }
}

@Composable
private fun NoOthers(modifier: Modifier = Modifier) =
  Text("No other video player is installed on this device. VLC and MX Player are two that work.", modifier, style = Type.Body, color = Quiet)

/** The app's own icon, as on the device's home screen. */
@Composable
private fun Logo(player: OtherPlayer?, size: Dp) {
  val context = LocalContext.current
  val icon: ImageBitmap? = remember(player) {
    runCatching {
      val drawable = if (player == null) context.getDrawable(R.mipmap.ic_launcher) else context.packageManager.getApplicationIcon(player.packageName)
      drawable?.toBitmap(192, 192)?.asImageBitmap()
    }.getOrNull()
  }
  if (icon != null) Image(icon, null, Modifier.size(size)) else Icon(Icons.Film, null, Modifier.size(size * 0.7f))
}
