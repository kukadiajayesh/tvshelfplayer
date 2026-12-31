package com.tv.shelf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.tv.shelf.player.R
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.infoKey
import kotlin.math.abs
import kotlinx.coroutines.launch

/** Where the title of the shelf that has the focus comes to rest, just below the bar at the top. */
private val SHELF_TOP = 126.dp
/** From there to the cards. */
private val SHELF_TITLE = 38.dp

/** Keeps what is selected at the same place and moves the rest under it. */
@OptIn(ExperimentalFoundationApi::class)
class RestAt(private val place: Float) : BringIntoViewSpec {
  /** While somebody else does the scrolling. */
  var isOff = false
  override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = if (isOff) 0f else offset - place
}

/** Home on a TV, a tablet, or a phone on its side: one film over the whole screen, and the shelves come up over it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WideHome(home: HomeContent, actions: HomeActions, list: LazyListState) {
  val layout = LocalLayout.current
  val density = LocalDensity.current
  val featured = home.featured
  val scope = rememberCoroutineScope()
  val hasMovieInfo = LocalMovies.current.isNotEmpty()
  val rows = remember(home.movies, layout.columns) { home.movies.chunked(layout.columns) }
  val focus = rememberFocusMemory(
    "play".takeIf { featured != null } ?: home.started.firstOrNull()?.let { "continue|${it.id}" } ?: home.recentIds.firstOrNull()?.let { "recent|$it" }
      ?: home.all.folders.firstOrNull()?.let { "all|${it.id}" } ?: home.all.looseVideos.firstOrNull()?.let { "all|${it.id}" }
  )

  val keys = home.parts
  /** The part of the list with the focus. */
  var row by rememberSaveable { mutableIntStateOf(0) }
  /** The highest one with anything to select: the film, or else the first shelf, or else the first row of movies. */
  val firstRow = if (featured != null) 0 else if (keys.size > 2) 1 else keys.size
  val series = remember { FocusRequester() }
  val movies = remember { FocusRequester() }
  val other = remember { FocusRequester() }
  val top = if (featured != null) other else when (keys[1]) { "series" -> series; "all" -> movies; else -> other }
  val vertical = remember(density) { with(density) { RestAt((SHELF_TOP + SHELF_TITLE).toPx()) } }

  fun jump(key: String, target: FocusRequester) {
    scope.launch {
      vertical.isOff = true
      list.animateScrollToItem(keys.indexOf(key), if (key == "top") 0 else -with(density) { SHELF_TOP.roundToPx() })
      if (layout.isTv) runCatching { target.requestFocus() }
      vertical.isOff = key == "top" && featured != null
    }
  }
  // Up to the top first, and only from there out of the app.
  if (layout.isTv) BackToTop({ row > firstRow }) { jump("top", top) }

  val heroHeight = (layout.height * 0.775f).coerceIn(270.dp, 580.dp)
  val isFar by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > with(density) { 100.dp.toPx() } } }
  val section by remember(keys) {
    derivedStateOf {
      // A little lower than where a shelf comes to rest, which depends on the size of the text.
      val line = with(density) { (SHELF_TOP + 30.dp).toPx() }
      when (keys.getOrNull(list.layoutInfo.visibleItemsInfo.lastOrNull { it.offset <= line }?.index ?: 0)) {
        "series" -> "series"
        // The rows of films have no key of their own in the list.
        "all", null -> "all"
        else -> "top"
      }
    }
  }

  @Composable
  fun Part(index: Int, key: String, content: @Composable () -> Unit) {
    Box(
      Modifier.fillMaxWidth().fadesAtTop(list, key, layout.isTv).onFocusChanged {
        if (!it.hasFocus) return@onFocusChanged
        row = index
        if (index == 0) {
          // The film is only complete with everything above it.
          vertical.isOff = true
          scope.launch { list.animateScrollToItem(0) }
        } else vertical.isOff = false
      }
    ) { content() }
  }

  Layered(behind = {
    if (featured != null) FeaturedBackdrop(featured) { isFar } else AmbientBackground()
    CompositionLocalProvider(LocalBringIntoViewSpec provides vertical) {
      LazyColumn(Modifier.fillMaxSize().then(if (layout.isTv) Modifier else Modifier.fadesUnderBar(list, layout.edgeTop + 44.dp)), list, contentPadding = PaddingValues(bottom = EdgeBottom)) {
        item(key = "top") {
          if (featured != null) Part(0, "top") { Hero(home, featured, actions, heroHeight, focus, top) { isFar } }
          // Room for the bar, and for the explanation of a problem below it.
          else Spacer(Modifier.height(EdgeTop + if (home.state.news.isProblem) 128.dp else 60.dp))
        }
        fun shelf(key: String, title: String, note: String?, requester: FocusRequester?, cards: LazyListScope.() -> Unit) = item(key = key) {
          Part(keys.indexOf(key), key) { Shelf(title, note, requester, cards) }
        }
        val width = Modifier.width(layout.cardWidth)
        if (home.started.isNotEmpty()) shelf("continue", "Continue watching", null, other.takeIf { featured == null }) {
          itemsIndexed(home.started, key = { _, it -> it.id }) { _, it -> StartedCard(it, home, { actions.onVideo(it) }, width.remembered(focus, "continue|${it.id}")) }
        }
        if (home.recent.isNotEmpty()) shelf("recent", "Recently added", null, other.takeIf { featured == null && home.started.isEmpty() }) {
          itemsIndexed(home.recent, key = { index, _ -> home.recentIds[index] }) { index, it -> RecentCard(it, home, actions, width.remembered(focus, "recent|${home.recentIds[index]}")) }
        }
        if (home.all.series.isNotEmpty()) shelf("series", "Series", if (home.all.series.size == 1) "1 show" else "${home.all.series.size} shows", series) {
          itemsIndexed(home.all.series, key = { _, it -> it.id }) { _, it -> SeriesCard(it, { actions.onSeries(it) }, width.remembered(focus, it.id)) }
        }
        item(key = "all") { Box(Modifier.fadesAtTop(list, "all", layout.isTv).height(SHELF_TITLE)) { ShelfTitle("All movies", if (home.movieCount == 0) "No videos here" else videoCount(home.movieCount)) } }
        // On a TV the row number never changes for another reason than new films, and then the selected one should stay.
        itemsIndexed(rows, key = { index, films -> if (layout.isTv) "row|$index" else films.first().let { if (it is Folder) it.id else (it as Video).id } }) { index, films ->
          Part(keys.size + index, if (layout.isTv) "row|$index" else films.first().let { if (it is Folder) it.id else (it as Video).id }) {
            Row(
              (if (index == 0) Modifier.focusRequester(movies) else Modifier).keepsSideways().padding(start = EdgeH, end = EdgeH, bottom = 24.dp),
              horizontalArrangement = Arrangement.spacedBy(layout.gap),
            ) {
              films.forEach {
                if (it is Folder) FolderCard(it, { actions.onFolder(it) }, Modifier.weight(1f).remembered(focus, "all|${it.id}"))
                else if (it is Video) FilmCard(it, home.all, home.films, home.progress, { actions.onFilm(it) }, Modifier.weight(1f).remembered(focus, "all|${it.id}"))
              }
              repeat(layout.columns - films.size) { Spacer(Modifier.weight(1f)) }
            }
          }
        }
        // TMDB asks for this wherever its data is used.
        if (hasMovieInfo) item(key = "credits") { Credits(Modifier.padding(horizontal = EdgeH)) }
      }
    }
  }, Modifier.fillMaxSize()) {
    // While the viewer is in the lists, going up means the row above, never the bar that floats over it.
    // And down has to be spelled out: the list lies behind the bar, not below it, so the search for the next one skips it.
    Header(home, actions, { isFar }, Modifier.focusProperties {
      canFocus = row <= firstRow
      down = top
    }) {
      Tabs(
        listOfNotNull(
          Tab("Home", null, section == "top") { jump("top", top) },
          Tab("Series", null, section == "series") { jump("series", series) }.takeIf { home.all.series.isNotEmpty() },
          Tab("Movies", null, section == "all") { jump("all", movies) },
          Tab("Search", Icons.Search, false, actions.onSearch),
          Tab("Settings", Icons.Settings, false, actions.onSettings),
        )
      )
    }
  }
}

/** Apart from the rest, so that a change of row does not compose all of Home again. */
@Composable
private fun BackToTop(isBelow: () -> Boolean, onBack: () -> Unit) = BackHandler(isBelow(), onBack)

/** What has gone past the top makes way for the bar there. */
private fun Modifier.fadesAtTop(list: LazyListState, key: Any, isTv: Boolean) = graphicsLayer {
  val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return@graphicsLayer
  alpha = when {
    key == "top" -> 1f - -item.offset / 190.dp.toPx()
    // With a remote everything stops at a shelf, so the one before it can go completely.
    isTv -> (item.offset + 20.dp.toPx()) / 100.dp.toPx()
    else -> 1f
  }.coerceIn(0f, 1f)
}

/** A finger stops anywhere. So there the list fades out just below the bar, which ends at [bottom]. */
private fun Modifier.fadesUnderBar(list: LazyListState, bottom: Dp) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
  drawContent()
  val scrolled = if (list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / 100.dp.toPx()).coerceAtMost(1f)
  if (scrolled > 0f) drawRect(
    Brush.verticalGradient(0f to Color.Black.copy(alpha = 1 - scrolled), 1f to Color.Black, startY = (bottom - 14.dp).toPx(), endY = (bottom + 18.dp).toPx()),
    blendMode = BlendMode.DstIn,
  )
}

@Composable
fun Credits(modifier: Modifier = Modifier) {
  Text("Descriptions, pictures and ratings: TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB.", modifier, style = Type.Note, color = Quiet)
}

@Composable
fun ShelfTitle(title: String, note: String?, modifier: Modifier = Modifier) {
  Row(modifier.padding(horizontal = EdgeH), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(title, Modifier.alignByBaseline(), style = Type.Section)
    if (note != null) Text(note, Modifier.alignByBaseline(), style = Type.Note, color = Quiet)
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Shelf(title: String, note: String?, requester: FocusRequester? = null, cards: LazyListScope.() -> Unit) {
  val layout = LocalLayout.current
  val density = LocalDensity.current
  // The first two cards stay where they are; from then on the shelf moves instead.
  val spec = remember(density, layout) { with(density) { RestAt((layout.edgeH + layout.cardWidth + layout.gap).toPx()) } }
  Column {
    ShelfTitle(title, note)
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
      LazyRow(
        Modifier.keepsSideways().then(if (requester != null) Modifier.focusRequester(requester) else Modifier).focusRestorer(),
        contentPadding = PaddingValues(start = EdgeH, end = EdgeH, top = 12.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(layout.gap),
        content = cards,
      )
    }
  }
}

@Composable
private fun Hero(home: HomeContent, featured: Featured, actions: HomeActions, height: Dp, focus: FocusMemory, first: FocusRequester, isFar: () -> Boolean) {
  val film = featured.current ?: return
  val movies = LocalMovies.current
  val info = movies[film.infoKey]
  val (name, year) = nameAndYear(film, info)
  val layout = LocalLayout.current
  // Whoever is choosing a film must not lose it, and further down nobody sees them.
  var isChoosing by remember { mutableStateOf(false) }
  AutoAdvance(featured, isChoosing || isFar()) { featured.move(1) }
  Box(Modifier.fillMaxWidth().height(height).then(if (layout.isTv) Modifier else Modifier.swipes(featured::move)).keepsSideways().padding(start = EdgeH, end = EdgeH, bottom = 24.dp)) {
    Column(Modifier.align(Alignment.BottomStart).widthIn(max = 440.dp)) {
      Text(name, style = Type.fitting(name, Type.Hero), maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(listOfNotNull(year, info?.stars, home.all.source(film), film.details).joinToString(" · "), Modifier.padding(top = 8.dp), style = Type.Meta, color = Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (!info?.description.isNullOrEmpty() && !layout.isLow) Text(info.description, Modifier.padding(top = 8.dp).widthIn(max = 400.dp), style = Type.Body, maxLines = 3, overflow = TextOverflow.Ellipsis)
      Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        val left = home.films.progress(film, home.progress)?.takeIf { it.isResumable }?.status()
        PillButton(if (left != null) "Resume, $left" else "Play", { actions.onVideo(home.best(film)) }, Modifier.focusRequester(first).remembered(focus, "play"), Icons.Play, isMain = true)
        PillButton("Details", { actions.onFilm(film) }, Modifier.remembered(focus, "details"))
      }
    }
    if (featured.films.size > 1 && layout.width < 760.dp) Row(Modifier.align(Alignment.BottomEnd).padding(bottom = 18.dp).clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
      // No room for pictures, but at least a sign that there is more to swipe to.
      repeat(featured.films.size) { index ->
        val isCurrent = index == featured.index
        Box(Modifier.size(if (isCurrent) 26.dp else 7.dp, 7.dp).drawBehind { drawElapsed(featured, isCurrent, Offset.Zero, size) })
      }
    } else if (featured.films.size > 1) Row(Modifier.align(Alignment.BottomEnd).onFocusChanged { isChoosing = it.hasFocus }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      featured.films.forEach { Thumb(it, featured, nameAndYear(it, movies[it.infoKey]).first, { actions.onFilm(it) }, focus) }
    }
  }
}

/** Calls [onSwipe] with 1 for a swipe to the next one and -1 for one back. */
@Composable
private fun Modifier.swipes(onSwipe: (Int) -> Unit): Modifier {
  val action by rememberUpdatedState(onSwipe)
  return pointerInput(Unit) {
    var distance = 0f
    detectHorizontalDragGestures(
      onDragStart = { distance = 0f },
      onDragEnd = { if (abs(distance) > 48.dp.toPx()) action(if (distance < 0) 1 else -1) },
    ) { change, amount ->
      change.consume()
      distance += amount
    }
  }
}

/** Shows its film as soon as it is selected, and opens it when pressed: on the way back to the buttons lie the other films. */
@Composable
private fun Thumb(film: Video, featured: Featured, name: String, onOpen: () -> Unit, focus: FocusMemory) {
  val shape = RoundedCornerShape(8.dp)
  val isCurrent = featured.current?.id == film.id
  Pressable(
    { if (isCurrent) onOpen() else featured.show(film) }, Modifier.size(64.dp, 36.dp).remembered(focus, "thumb|${film.id}").onFocusChanged { if (it.isFocused) featured.show(film) },
    shape, rest = null, lift = 1.18f, label = name,
  ) {
    val picture = featured.picture(film) ?: return@Pressable
    Image(
      remember(picture) { picture.asImageBitmap() }, null,
      Modifier.fillMaxSize().graphicsLayer { this.shape = shape; clip = true; alpha = if (isCurrent) 1f else 0.62f }.then(if (isCurrent) Modifier.border(2.dp, Color.White, shape) else Modifier)
        .drawWithContent {
          drawContent()
          if (!isCurrent) return@drawWithContent
          val inset = 7.dp.toPx()
          drawRect(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f)))
          drawElapsed(featured, isCurrent = true, Offset(inset, size.height - inset - 3.dp.toPx()), Size(size.width - 2 * inset, 3.dp.toPx()))
        },
      contentScale = ContentScale.Crop,
    )
  }
}

/** The name of the app, the places to go, and what is happening with the PCs. */
@Composable
private fun BoxScope.Header(home: HomeContent, actions: HomeActions, isFar: () -> Boolean, modifier: Modifier, tabs: @Composable () -> Unit) {
  val layout = LocalLayout.current
  val news = home.state.news
  // The button has no room for it, so a problem is explained below, as long as nothing else is there.
  if (news.isProblem && !isFar()) {
    Text(news.text, Modifier.align(Alignment.TopEnd).padding(end = EdgeH, top = EdgeTop + 52.dp).widthIn(max = 372.dp).panel(Panel.Menu, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 10.dp), style = Type.balanced(Type.Note), color = Alarm, textAlign = TextAlign.End, maxLines = 3, overflow = TextOverflow.Ellipsis)
  }
  Row(modifier.align(Alignment.TopCenter).fillMaxWidth().padding(start = EdgeH, end = EdgeH, top = EdgeTop), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f)) { if (layout.width >= 700.dp) Text(stringResource(R.string.app_name), style = Type.Row.copy(fontWeight = FontWeight.Bold), maxLines = 1) }
    tabs()
    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { News(news, actions.onRefresh, isShort = layout.width < 880.dp) }
  }
}

/** Says where the videos come from or what is wrong there, and looks again when pressed. */
@Composable
fun News(news: SourceNews, onRefresh: () -> Unit, isShort: Boolean) {
  Pressable(onRefresh, Modifier.height(44.dp).then(if (isShort) Modifier.width(44.dp) else Modifier.padding(start = 16.dp)), rest = Panel.Button, label = "${news.text}. Look again") {
    val ink = LocalContentColor.current
    val color = if (news.isProblem && ink == Color.White) Alarm else ink
    val sign: @Composable () -> Unit = { if (news.isBusy) Waiting(dot = 5.dp) else Icon(if (news.isProblem) Icons.Alert else Icons.Refresh, null, Modifier.size(18.dp), tint = color) }
    if (isShort) sign() else Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
      // The whole sentence only fits on one line from the width of a TV on.
      val text = if (news.isProblem || news.isBusy && LocalLayout.current.width < 960.dp) news.short else news.text
      Text(text, Modifier.weight(1f, fill = false), style = Type.balanced(Type.Note).copy(fontWeight = FontWeight.SemiBold), color = color, textAlign = TextAlign.End, maxLines = if (news.isBusy || news.isProblem) 1 else 2, overflow = TextOverflow.Ellipsis)
      sign()
    }
  }
}

class Tab(val name: String, val icon: ImageVector?, val isCurrent: Boolean, val onClick: () -> Unit)

@Composable
private fun Tabs(tabs: List<Tab>) {
  val places = remember { mutableStateMapOf<String, Pair<Float, Float>>() }
  Box(Modifier.height(44.dp).panel(Panel.Bar, CircleShape).padding(4.dp)) {
    tabs.firstOrNull { it.isCurrent }?.let { places[it.name] }?.let { (left, width) -> Marker(left, width, isLit = false) }
    Row(Modifier.fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
      tabs.forEach { tab ->
        Pressable(
          tab.onClick, Modifier.fillMaxHeight().onPlaced { places[tab.name] = it.positionInParent().x to it.size.width.toFloat() },
          rest = null, label = tab.name, role = Role.Tab,
        ) {
          if (tab.icon != null) Icon(tab.icon, null, Modifier.padding(horizontal = 13.dp).size(19.dp)) else Text(tab.name, Modifier.padding(horizontal = 16.dp), style = Type.Meta)
        }
      }
    }
  }
}
