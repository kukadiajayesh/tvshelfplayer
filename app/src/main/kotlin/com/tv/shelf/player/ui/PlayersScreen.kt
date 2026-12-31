package com.tv.shelf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tv.shelf.player.player.OtherPlayer

/** The built-in player and all others on this device. [onPick] gets null for the built-in one. */
@Composable
fun PlayersScreen(title: String, subtitle: String, players: List<OtherPlayer>, selected: OtherPlayer?, onPick: (OtherPlayer?) -> Unit) {
  val focus = rememberFocusMemory(selected?.packageName ?: BUILT_IN, exists = { key -> key == BUILT_IN || players.any { it.packageName == key } })
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = EdgeH, vertical = EdgeV), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    item(key = "title") {
      Column(Modifier.padding(bottom = 6.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    item(key = BUILT_IN) {
      Entry("TvShelfPlayer", "The built-in player. Goes on to the next episode by itself.", "Your usual player".takeIf { selected == null }, false, { onPick(null) }, Modifier.remembered(focus, BUILT_IN))
    }
    items(players, key = { it.packageName }) { player ->
      Entry(player.label, player.note, "Your usual player".takeIf { player == selected }, false, { onPick(player) }, Modifier.remembered(focus, player.packageName))
    }
    if (players.isEmpty()) item(key = "none") {
      Text("No other video player is installed on this device. VLC and MX Player are two that work.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

private const val BUILT_IN = "built-in"
