package com.tv.shelf.player.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.R
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.infoKey
import kotlinx.coroutines.launch

/** Home on a phone held upright: the newest films to leaf through, and everything else below them. */
@Composable
fun NarrowHome(home: HomeContent, actions: HomeActions, list: LazyListState) {
  val layout = LocalLayout.current
  val scope = rememberCoroutineScope()
  val hasMovieInfo = LocalMovies.current.isNotEmpty()
  val rows = remember(home.movies, layout.columns) { home.movies.chunked(layout.columns) }
  val keys = home.parts
  val section by remember(keys) {
    derivedStateOf {
      // What fills the middle of the screen counts, or at the end of a short list what is last.
      val seen = list.layoutInfo.visibleItemsInfo
      val at = if (!list.canScrollForward && list.canScrollBackward) seen.lastOrNull() else seen.lastOrNull { it.offset <= list.layoutInfo.viewportEndOffset / 3 }
      when (keys.getOrNull(at?.index ?: 0)) {
        "series" -> "series"
        "all", null -> "all"
        else -> "top"
      }
    }
  }
  val isScrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
  fun jump(key: String) = scope.launch { list.animateScrollToItem(keys.indexOf(key), if (key == "top") 0 else -list.layoutInfo.viewportEndOffset / 8) }

  Layered(behind = {
    Box(Modifier.fillMaxSize().background(Night))
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 100.dp + layout.safeBottom), verticalArrangement = Arrangement.spacedBy(16.dp)) {
      item(key = "top") {
        Column {
          if (Look.isMaterial) Row(Modifier.fillMaxWidth().padding(start = EdgeH, end = EdgeH, top = EdgeTop, bottom = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), Modifier.weight(1f), style = Type.Title)
            ViewerButton(actions.onAccount)
          }
          Box(Modifier.fillMaxWidth()) {
            if (home.featured != null) FilmPager(home, home.featured, actions, (layout.height * 0.64f).coerceIn(380.dp, 600.dp))
            else if (!Look.isMaterial) Spacer(Modifier.height(EdgeTop + 44.dp))
            if (!Look.isMaterial) ViewerButton(actions.onAccount, Modifier.align(Alignment.TopEnd).padding(end = EdgeH, top = EdgeTop))
          }
          Row(Modifier.padding(start = EdgeH, end = EdgeH, top = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            val news = home.state.news
            Text(news.text, Modifier.weight(1f), style = Type.Note, color = if (news.isProblem) Alarm else Quiet)
            if (news.isBusy) Waiting(dot = 6.dp) else RoundButton(Icons.Refresh, "Look for new videos", actions.onRefresh, size = 44.dp)
          }
          FlowRow(Modifier.padding(start = EdgeH, end = EdgeH, top = 12.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp)) {
            PillButton("Photos", actions.onPhotos, icon = Icons.Photos, height = 44.dp)
            PillButton("Files", actions.onFiles, icon = Icons.Folder, height = 44.dp)
            PillButton("Torrent", actions.onTorrent, icon = Icons.Torrent, height = 44.dp)
          }
        }
      }
      val width = Modifier.width(layout.cardWidth)
      if (home.started.isNotEmpty()) item(key = "continue") {
        Shelf("Continue watching", null) {
          itemsIndexed(home.started, key = { _, it -> it.id }) { _, it -> StartedCard(it, home, { actions.onVideo(it) }, width) }
        }
      }
      if (home.recent.isNotEmpty()) item(key = "recent") {
        Shelf("Recently added", null) {
          itemsIndexed(home.recent, key = { index, _ -> home.recentIds[index] }) { _, it -> RecentCard(it, home, actions, width) }
        }
      }
      if (home.all.series.isNotEmpty()) item(key = "series") {
        Shelf("Series", if (home.all.series.size == 1) "1 show" else "${home.all.series.size} shows") {
          itemsIndexed(home.all.series, key = { _, it -> it.id }) { _, it -> SeriesCard(it, { actions.onSeries(it) }, width) }
        }
      }
      item(key = "all") { ShelfTitle("All movies", if (home.movieCount == 0) "No videos here" else videoCount(home.movieCount)) }
      itemsIndexed(rows, key = { _, films -> films.first().let { if (it is Folder) it.id else (it as Video).id } }) { _, films ->
        Row(Modifier.padding(horizontal = EdgeH), horizontalArrangement = Arrangement.spacedBy(layout.gap)) {
          films.forEach {
            if (it is Folder) FolderCard(it, { actions.onFolder(it) }, Modifier.weight(1f))
            else if (it is Video) FilmCard(it, home.all, home.films, home.progress, { actions.onFilm(it) }, Modifier.weight(1f))
          }
          repeat(layout.columns - films.size) { Spacer(Modifier.weight(1f)) }
        }
      }
      if (hasMovieInfo) item(key = "credits") { Credits(Modifier.padding(horizontal = EdgeH)) }
    }
  }, Modifier.fillMaxSize()) {
    TopEdge(isScrolled)
    BottomBar(
      listOfNotNull(
        Place("Home", Icons.Home, section == "top") { jump("top") },
        Place("Series", Icons.Series, section == "series") { jump("series") }.takeIf { home.all.series.isNotEmpty() },
        Place("Movies", Icons.Film, section == "all") { jump("all") },
        Place("Search", Icons.Search, false, actions.onSearch),
        Place("Settings", Icons.Settings, false, actions.onSettings),
      )
    )
  }
}

/**
 * The pictures stay under the finger, go on at the speed they are let go with, and can be caught again on the way.
 * What is said about the film does not go along: it stays where it is and changes.
 */
@Composable
private fun FilmPager(home: HomeContent, featured: Featured, actions: HomeActions, height: Dp) {
  val isMaterial = Look.isMaterial
  val pager = rememberPagerState(featured.index) { featured.films.size }
  val movies = LocalMovies.current
  val scope = rememberCoroutineScope()
  LaunchedEffect(pager.settledPage) { featured.films.getOrNull(pager.settledPage)?.let(featured::show) }
  // Not from here: the pager starting to move pauses this, and that would stop it again.
  AutoAdvance(featured, pager.isScrollInProgress) { scope.launch { pager.animateScrollToPage((pager.settledPage + 1) % featured.films.size, animationSpec = settling()) } }
  // In Material the films are cards, and a little of the next one shows.
  val start = if (isMaterial) EdgeH else 0.dp
  val end = if (isMaterial) 56.dp else 0.dp
  val bottom = if (isMaterial) 32.dp else 0.dp
  Box(Modifier.fillMaxWidth().height(height)) {
    HorizontalPager(
      pager, Modifier.fillMaxSize().padding(bottom = bottom), contentPadding = PaddingValues(start = start, end = end), pageSpacing = if (isMaterial) 8.dp else 0.dp,
      flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = settling()), key = { featured.films.getOrNull(it)?.id ?: it },
    ) { page ->
      val film = featured.films.getOrNull(page) ?: return@HorizontalPager
      val name = nameAndYear(film, movies[film.infoKey]).first
      Box(Modifier.fillMaxSize().clip(if (isMaterial) RoundedCornerShape(40.dp) else RectangleShape).clickable(null, indication = null, role = Role.Button) { actions.onFilm(film) }.semantics { contentDescription = name }) {
        val picture = featured.picture(film)
        if (picture != null) FullPicture(remember(picture) { picture.asImageBitmap() }, Modifier.graphicsLayer {
          // Moves slower than the page it is on, as if it were further away.
          val away = ((pager.currentPage - page) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
          if (isMaterial) {
            // Beside a card there is more to see, so the picture has to be wider than the card for this.
            scaleX = 1.24f
            scaleY = 1.24f
            translationX = away * size.width * 0.12f
          } else translationX = away * size.width * 0.35f
        })
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Night.copy(alpha = 0.3f), 0.24f to Color.Transparent, 0.4f to Color.Transparent, 0.82f to Night.copy(alpha = 0.8f), 1f to Night)))
      }
    }
    // Changes when the next picture has come halfway.
    val film = featured.films.getOrNull(pager.currentPage)
    if (film != null) Column(
      Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = start + 24.dp, end = end + 24.dp, bottom = bottom + 40.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      val info = movies[film.infoKey]
      val (name, year) = nameAndYear(film, info)
      Column(Modifier.clearAndSetSemantics {}) {
        MorphText(name, if (isMaterial) Type.Title else Type.fitting(name, Type.Page), textAlign = TextAlign.Center, maxLines = 2)
        MorphText(listOfNotNull(year, info?.stars, film.details).joinToString(" · "), Type.Meta, Modifier.padding(top = 6.dp), Quiet, TextAlign.Center)
      }
      val left = home.films.progress(film, home.progress)?.takeIf { it.isResumable }?.status()
      PillButton(if (left != null) "Resume, $left" else "Play", { actions.onVideo(home.best(film)) }, Modifier.padding(top = 18.dp).animateContentSize(settling()), Icons.Play, isMain = true)
    }
    if (featured.films.size > 1) Row(Modifier.align(Alignment.BottomCenter).clearAndSetSemantics {}) {
      repeat(featured.films.size) { index ->
        val isCurrent = pager.targetPage == index
        val width by animateDpAsState(if (isCurrent) 28.dp else 7.dp, settling(), label = "dot")
        Box(Modifier.size(width + 13.dp, 32.dp).clickable(null, indication = null) { scope.launch { pager.animateScrollToPage(index, animationSpec = settling()) } }, contentAlignment = Alignment.Center) {
          Box(Modifier.size(width, 7.dp).drawBehind { drawElapsed(featured, isCurrent, Offset.Zero, size) })
        }
      }
    }
  }
}

private class Place(val name: String, val icon: ImageVector, val isCurrent: Boolean, val onClick: () -> Unit)

@Composable
private fun BoxScope.BottomBar(places: List<Place>) {
  val spots = remember { mutableStateMapOf<String, Pair<Float, Float>>() }
  Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp + LocalLayout.current.safeBottom).height(64.dp).panel(Panel.Bar, CircleShape).padding(5.dp)) {
    places.firstOrNull { it.isCurrent }?.let { spots[it.name] }?.let { (left, width) -> Marker(left, width, isLit = Look.isMaterial) }
    Row {
      places.forEach { place ->
        Column(
          Modifier.width(66.dp).fillMaxHeight()
            .onPlaced { spots[place.name] = it.positionInParent().x to it.size.width.toFloat() }
            .clickable(null, indication = null, role = Role.Tab, onClick = place.onClick)
            .semantics { selected = place.isCurrent },
          horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
          val ink = if (Look.isMaterial && place.isCurrent) OnLit else Ink
          Icon(place.icon, null, Modifier.size(23.dp), tint = ink)
          Text(place.name, style = Type.Tab, color = ink)
        }
      }
    }
  }
}
