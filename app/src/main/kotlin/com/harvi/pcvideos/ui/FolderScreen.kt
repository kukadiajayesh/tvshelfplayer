package com.harvi.pcvideos.ui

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
import com.harvi.pcvideos.data.Folder
import com.harvi.pcvideos.data.Progress
import com.harvi.pcvideos.data.Video
import com.harvi.pcvideos.data.driveLetter

@Composable
fun FolderScreen(folder: Folder, progress: Map<String, Progress>, onFolder: (Folder) -> Unit, onVideo: (Video) -> Unit) {
  // Start on the episode to watch next, not always on the first one.
  val next = folder.videos.firstOrNull { progress[it.id]?.isWatched != true }
  val focus = rememberFocusMemory(folder.folders.firstOrNull()?.id ?: (next ?: folder.videos.firstOrNull())?.id)
  LazyVerticalGrid(
    GridCells.Fixed(4),
    Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = EdgeH, vertical = EdgeV),
    horizontalArrangement = Arrangement.spacedBy(20.dp),
    verticalArrangement = Arrangement.spacedBy(24.dp),
  ) {
    item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
      Column(Modifier.padding(bottom = 4.dp)) {
        Text(folder.name, style = MaterialTheme.typography.headlineMedium)
        val drive = driveLetter(folder.share)?.let { "$it:" } ?: folder.share
        Text("$drive\\${folder.path}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    items(folder.folders, key = { it.id }) { FolderCard(it, { onFolder(it) }, Modifier.remembered(focus, it.id)) }
    items(folder.videos, key = { it.id }) { VideoCard(it, progress[it.id], { onVideo(it) }, Modifier.remembered(focus, it.id)) }
  }
}
