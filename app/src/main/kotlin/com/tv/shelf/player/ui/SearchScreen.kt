package com.tv.shelf.player.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.Films
import com.tv.shelf.player.movies.Search
import com.tv.shelf.player.movies.SearchResults
import com.tv.shelf.player.movies.infoKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Something that was found: a [Series], a [Video] or a [Folder]. */
private class Found(val id: String, val item: Any)

/** For coming back from a result: then the selection has to find it again at once. */
private var lastAnswer: Pair<String, SearchResults>? = null

@OptIn(ExperimentalFoundationApi::class)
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
  /** 0 for everything, then as in the bar below. */
  var kind by rememberSaveable { mutableIntStateOf(0) }
  val movies = LocalMovies.current
  // There may be thousands of names to go through, and the next letter must not have to wait for that.
  val answer by produceState(remember { lastAnswer?.takeIf { it.first == query } ?: ("" to SearchResults(emptyList(), emptyList(), emptyList())) }, query, films) {
    value = withContext(Dispatchers.Default) { query to Search.find(query, state, all, films, movies) }.also { lastAnswer = it }
  }
  val (answered, results) = answer
  val groups = remember(results) { listOf(results.videos.map { Found(it.id, it) }, results.series.map { Found(it.id, it) }, results.folders.map { Found(it.id, it) }) }
  val found = remember(groups, kind) { if (kind == 0) groups[1] + groups[0] + groups[2] else groups[kind - 1] }
  val focus = rememberFocusMemory(FIELD, exists = { key -> key == FIELD || found.any { it.id == key } })
  var selected by remember { mutableStateOf<String?>(null) }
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

  val current = found.firstOrNull { it.id == selected } ?: found.firstOrNull()
  fun coverOf(it: Found) = when (val item = it.item) {
    is Series -> item.episodes.first().video to movies[item.infoKey]
    is Folder -> item.allVideos().first().let { cover -> cover to movies[cover.infoKey] }
    else -> (item as Video) to movies[item.infoKey]
  }
  val picture = current?.let(::coverOf)?.let { (video, info) -> rememberPicture(video, info?.backdrop) }
  if (picture != null) SoftBackground(picture) else AmbientBackground()

  @Composable
  fun Card(it: Found, modifier: Modifier) {
    val placed = modifier.remembered(focus, it.id).onFocusChanged { s -> if (s.hasFocus) selected = it.id }
    when (val item = it.item) {
      is Series -> SeriesCard(item, { onSeries(item) }, placed)
      is Folder -> FolderCard(item, { onFolder(item) }, placed)
      is Video -> FilmCard(item, all, films, progress, { onVideo(item) }, placed)
    }
  }

  val layout = LocalLayout.current
  val bar = remember { FocusRequester() }
  val hasBar = query.isNotBlank() && !results.isEmpty
  Column(Modifier.fillMaxSize().padding(top = EdgeTop)) {
    Row(Modifier.padding(horizontal = EdgeH), Arrangement.spacedBy(if (layout.isNarrow) 10.dp else 16.dp), Alignment.CenterVertically) {
      val height = if (layout.isNarrow || layout.isLow) 54.dp else 64.dp
      if (layout.isNarrow) RoundButton(Icons.Back, "Back", LocalBack.current, size = height)
      Field(
        "Search movies and shows", query, { query = it },
        // Down to the bar, which is nearer, and not to the results, which are only wider.
        Modifier.weight(1f).focusProperties { down = if (hasBar) bar else FocusRequester.Default }.remembered(focus, FIELD, always = query.isEmpty()),
        hint = if (layout.isNarrow) "Search" else "Movies, series and folders", style = if (height > 60.dp) Type.Title.copy(fontWeight = FontWeight.SemiBold, fontSize = Type.Title.fontSize * 0.85f) else Type.Row, imeAction = ImeAction.Done,
      ) { isFocused, text ->
        Row(
          Modifier.height(height).panel(Panel.Bar, CircleShape).fieldFrame(isFocused, CircleShape, Color.Transparent).padding(horizontal = 22.dp),
          Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
          Icon(Icons.Search, null, Modifier.size(26.dp), tint = fieldInk(isFocused))
          text()
        }
      }
      if (voice != null) RoundButton(Icons.Microphone, "Search by voice", { listen.launch(voice) }, size = height)
    }
    if (hasBar) {
      val names = listOf("All", "Movies", "Series", "Folders")
      Segments(names.mapIndexed { index, name -> "$name ${if (index == 0) groups.sumOf { it.size } else groups[index - 1].size}" }, kind, { kind = it }, Modifier.focusRequester(bar).padding(start = EdgeH, end = EdgeH, top = 16.dp))
    }
    val word = query.trim()
    val note = when {
      word.isEmpty() -> if (voice != null) "Type part of a name, or press the microphone and say it." else "Type part of a name."
      answered != query && results.isEmpty -> ""
      results.isEmpty -> "Nothing found for “$word”. Try fewer letters."
      found.isEmpty() -> "No ${listOf("movies", "series", "folders")[kind - 1]} with that name. Try All."
      else -> null
    }
    if (note != null) {
      Text(note, Modifier.padding(horizontal = EdgeH, vertical = 32.dp).widthIn(max = 640.dp), style = Type.Section.copy(fontSize = Type.Title.fontSize * 0.72f, lineHeight = Type.Title.lineHeight * 0.85f))
      return@Column
    }
    if (layout.isNarrow || layout.isLow) {
      LazyVerticalGrid(
        GridCells.Fixed(layout.columns), Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = EdgeH, end = EdgeH, top = 20.dp, bottom = EdgeBottom),
        horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalArrangement = Arrangement.spacedBy(20.dp),
      ) { items(found, key = { it.id }) { Card(it, Modifier) } }
      return@Column
    }
    val density = LocalDensity.current
    val width = 296.dp
    val spec = remember(density, layout) { with(density) { RestAt((layout.edgeH + width + 26.dp).toPx()) } }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
      LazyRow(
        Modifier.keepsSideways(above = bar).focusRestorer(), contentPadding = PaddingValues(start = EdgeH, end = EdgeH, top = 26.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(26.dp),
      ) { items(found, key = { it.id }) { Card(it, Modifier.width(width)) } }
    }
    Box(Modifier.weight(1f).padding(start = EdgeH, end = EdgeH, bottom = EdgeBottom), contentAlignment = Alignment.CenterStart) {
      val description = current?.let(::coverOf)?.second?.description.orEmpty()
      Text(description, Modifier.widthIn(max = 640.dp), style = Type.Lead, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
  }
}

private const val FIELD = "field"
