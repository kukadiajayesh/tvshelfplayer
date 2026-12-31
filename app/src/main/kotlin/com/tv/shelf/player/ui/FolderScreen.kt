package com.tv.shelf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.driveLetter
import com.tv.shelf.player.data.isOnGoogleDrive

@Composable
fun FolderScreen(folder: Folder, all: AllInOne, progress: Map<String, Progress>, onFolder: (Folder) -> Unit, onVideo: (Video) -> Unit) {
  // Start on the episode to watch next, not always on the first one.
  val next = folder.videos.firstOrNull { all.progress(it, progress)?.isWatched != true }
  val focus = rememberFocusMemory(folder.folders.firstOrNull()?.id ?: (next ?: folder.videos.firstOrNull())?.id)
  LazyVerticalGrid(
    GridCells.Fixed(LocalLayout.current.columns),
    Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = EdgeH, vertical = EdgeV),
    horizontalArrangement = Arrangement.spacedBy(LocalLayout.current.gap),
    verticalArrangement = Arrangement.spacedBy(24.dp),
  ) {
    item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
      Column(Modifier.padding(bottom = 4.dp)) {
        Text(folder.name, style = MaterialTheme.typography.headlineMedium)
        val drive = driveLetter(folder.share)?.let { "$it:" } ?: PcShare.name(folder.share)
        Text(if (folder.isOnGoogleDrive) "Google Drive" else "$drive\\${folder.path}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    items(folder.folders, key = { it.id }) { FolderCard(it, { onFolder(it) }, Modifier.remembered(focus, it.id)) }
    items(folder.videos, key = { it.id }) { VideoCard(it, all.progress(it, progress), { onVideo(it) }, Modifier.remembered(focus, it.id)) }
  }
}
