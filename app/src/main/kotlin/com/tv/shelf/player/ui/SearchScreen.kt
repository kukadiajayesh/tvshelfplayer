package com.tv.shelf.player.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.Films
import com.tv.shelf.player.movies.Search

@Composable
fun SearchScreen(
  state: LibraryState,
  all: AllInOne,
  films: Films,
  progress: Map<String, Progress>,
  onSeries: (Series) -> Unit,
  onFolder: (Folder) -> Unit,
  onVideo: (Video) -> Unit,
) {
  var query by rememberSaveable { mutableStateOf("") }
  val movies = LocalMovies.current
  val results = remember(query, state.drives, films) { Search.find(query, state, all, films, movies) }
  val focus = rememberFocusMemory(FIELD, exists = { key ->
    key == FIELD || results.series.any { it.id == key } || results.folders.any { it.id == key } || results.videos.any { it.id == key }
  })
  val context = LocalContext.current
  val voice = remember {
    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
      .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
      .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say the name of a movie or show")
      .takeIf { it.resolveActivity(context.packageManager) != null }
  }
  val listen = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
    val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
    if (result.resultCode == Activity.RESULT_OK && !heard.isNullOrBlank()) query = heard
  }

  Column(Modifier.fillMaxSize().padding(top = EdgeV)) {
    Row(Modifier.padding(horizontal = EdgeH), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      Field("Search movies and shows", query, { query = it }, Modifier.weight(1f).remembered(focus, FIELD, always = query.isEmpty()), imeAction = ImeAction.Done)
      if (voice != null) OutlinedButton(onClick = { listen.launch(voice) }) { Text("Speak") }
    }
    if (query.isNotBlank() && results.isEmpty) {
      Text("Nothing found for “${query.trim()}”.", Modifier.padding(horizontal = EdgeH, vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
      return@Column
    }
    LazyVerticalGrid(
      GridCells.Fixed(LocalLayout.current.columns),
      Modifier.fillMaxSize(),
      contentPadding = PaddingValues(start = EdgeH, end = EdgeH, top = 20.dp, bottom = EdgeV),
      horizontalArrangement = Arrangement.spacedBy(LocalLayout.current.gap),
      verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
      fun title(text: String) = item(key = "title|$text", span = { GridItemSpan(maxLineSpan) }) { Text(text, style = MaterialTheme.typography.titleLarge) }
      if (results.series.isNotEmpty()) {
        title("Series")
        items(results.series, key = { it.id }) { SeriesCard(it, { onSeries(it) }, Modifier.remembered(focus, it.id)) }
      }
      if (results.videos.isNotEmpty()) {
        title("Videos")
        items(results.videos, key = { it.id }) { FilmCard(it, all, films, progress, { onVideo(it) }, Modifier.remembered(focus, it.id)) }
      }
      if (results.folders.isNotEmpty()) {
        title("Folders")
        items(results.folders, key = { it.id }) { FolderCard(it, { onFolder(it) }, Modifier.remembered(focus, it.id), all.source(it)) }
      }
    }
  }
}

private const val FIELD = "field"
