package com.tv.shelf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.tv.shelf.player.R
import com.tv.shelf.player.app
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.ArtSize
import com.tv.shelf.player.movies.infoKey
import kotlin.math.abs
import kotlinx.coroutines.launch

/** Where the title of the shelf that has the focus comes to rest, just below the bar at the top. Material has no bar there. */
private val Layout.shelfTop get() = if (Look.isMaterial) maxOf(40.dp, safeTop + 20.dp) else 126.dp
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
fun WideHome(home: HomeContent, actions: HomeActions, list: LazyListState, railWidth: Dp) {
  val layout = LocalLayout.current
  val density = LocalDensity.current
  val featured = home.featured
  val scope = rememberCoroutineScope()
  val hasMovieInfo = LocalMovies.current.isNotEmpty()
  val rows = remember(home.movies, layout.columns) { home.movies.chunked(layout.columns) }
  val focus = rememberFocusMemory(
    "play".takeIf { featured != null } ?: home.started.firstOrNull()?.let { "continue|${it.id}" } ?: home.recentIds.firstOrNull()?.let { "recent|$it" }
      ?: home.all.folders.firstOrNull()?.let { "all|${it.id}" } ?: home.all.looseVideos.firstOrNull()?.let { "all|${it.id}" },
    // Material has neither of these.
    exists = { !Look.isMaterial || it != "details" && !it.startsWith("thumb|") },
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
  val vertical = remember(density, layout) { with(density) { RestAt((layout.shelfTop + SHELF_TITLE).toPx()) } }

  fun jump(key: String, target: FocusRequester) {
    scope.launch {
      vertical.isOff = true
      list.animateScrollToItem(keys.indexOf(key), if (key == "top") 0 else -with(density) { layout.shelfTop.roundToPx() })
      if (layout.isTv) runCatching { target.requestFocus() }
      vertical.isOff = key == "top" && featured != null
    }
  }
  // Up to the top first, and only from there out of the app.
  if (layout.isTv) BackToTop({ row > firstRow }) { jump("top", top) }

  val rail = remember { FocusRequester() }.takeIf { Look.isMaterial }
  val content = remember { FocusRequester() }
  val heroHeight = (layout.height * 0.775f).coerceIn(270.dp, 580.dp)
  val isFar by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > with(density) { 100.dp.toPx() } } }
  val section by remember(keys) {
    derivedStateOf {
      // A little lower than where a shelf comes to rest, which depends on the size of the text.
      val line = with(density) { (layout.shelfTop + 30.dp).toPx() }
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

  val tabs = listOfNotNull(
    Tab("Home", null, section == "top", Icons.Home) { jump("top", top) },
    Tab("Series", null, section == "series", Icons.Series) { jump("series", series) }.takeIf { home.all.series.isNotEmpty() },
    Tab("Movies", null, section == "all", Icons.Film) { jump("all", movies) },
    Tab("Search", Icons.Search, false, Icons.Search, actions.onSearch),
    Tab("Photos", Icons.Photos, false, Icons.Photos, actions.onPhotos),
    Tab("Files", Icons.Folder, false, Icons.Folder, actions.onFiles),
    Tab("Torrent", Icons.Torrent, false, Icons.Torrent, actions.onTorrent),
    Tab("Settings", Icons.Settings, false, Icons.Settings, actions.onSettings),
  )

  Layered(behind = {
    if (rail != null) Box(Modifier.fillMaxSize().background(Night))
    else if (featured != null) FeaturedBackdrop(featured) { isFar } else AmbientBackground()
    CompositionLocalProvider(LocalBringIntoViewSpec provides vertical, LocalRail provides rail) {
      LazyColumn((if (rail == null) Modifier else Modifier.padding(start = railWidth).focusRequester(content)).fillMaxSize().then(if (layout.isTv || rail != null) Modifier else Modifier.fadesUnderBar(list, layout.edgeTop + 44.dp)), list, contentPadding = PaddingValues(bottom = EdgeBottom)) {
        item(key = "top") {
          if (rail != null) Part(0, "top") {
            Column(Modifier.padding(start = EdgeH, end = EdgeH, top = EdgeTop, bottom = 20.dp)) {
              Row(Modifier.keepsSideways(left = rail).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name), style = Type.Title.copy(fontSize = Type.Title.fontSize * 0.82f), maxLines = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                  News(home.state.news, actions.onRefresh, isShort = layout.width < 560.dp)
                  ViewerButton(actions.onAccount)
                }
              }
              if (home.state.news.isProblem) Text(home.state.news.text, Modifier.padding(top = 8.dp), style = Type.Note, color = Alarm, maxLines = 2, overflow = TextOverflow.Ellipsis)
              if (featured != null) Carousel(home, featured, actions, focus, top) { isFar }
            }
          }
          else if (featured != null) Part(0, "top") { Hero(home, featured, actions, heroHeight, focus, top) { isFar } }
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
              (if (index == 0) Modifier.focusRequester(movies) else Modifier).keepsSideways(left = rail).padding(start = EdgeH, end = EdgeH, bottom = 24.dp),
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
    if (rail != null) TopEdge(list.canScrollBackward)
    if (rail != null) return@Layered Rail(tabs, Modifier.width(railWidth), rail) { if (focus.last?.requestFocus(FocusDirection.Enter) != true) content.requestFocus() }
    // While the viewer is in the lists, going up means the row above, never the bar that floats over it.
    // And down has to be spelled out: the list lies behind the bar, not below it, so the search for the next one skips it.
    Header(home, actions, { isFar }, Modifier.focusProperties {
      canFocus = row <= firstRow
      down = top
    }) {
      Tabs(tabs)
    }
  }
}

/** Apart from the rest, so that a change of row does not compose all of Home again. */
@Composable
private fun BackToTop(isBelow: () -> Boolean, onBack: () -> Unit) = BackHandler(isBelow(), onBack)

/** What has gone past the top makes way for the bar there. */
private fun Modifier.fadesAtTop(list: LazyListState, key: Any, isTv: Boolean) = graphicsLayer {
  // Hardly anything in there overlaps, and a layer for it is too much for a TV.
  if (isTv) compositingStrategy = CompositingStrategy.ModulateAlpha
  val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return@graphicsLayer
  alpha = when {
    key == "top" -> 1f - -item.offset / 190.dp.toPx()
    // With a remote everything stops at a shelf, so the one before it can go completely.
    isTv -> (item.offset + 20.dp.toPx()) / (if (Look.isMaterial) 50.dp else 100.dp).toPx()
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
  val rail = LocalRail.current
  Column {
    ShelfTitle(title, note)
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
      LazyRow(
        Modifier.keepsSideways(left = rail).then(if (requester != null) Modifier.focusRequester(requester) else Modifier).focusRestorer(),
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
  val layout = LocalLayout.current
  // The selection is on one of the small pictures, and goes along.
  var isChoosing by remember { mutableStateOf(false) }
  val thumbs = remember(featured) { featured.all.associate { it.id to FocusRequester() } }
  fun next() {
    featured.move(1)
    if (isChoosing) featured.current?.let { thumbs.getValue(it.id).requestFocus() }
  }
  // Further down nobody sees them.
  AutoAdvance(featured, isFar(), ::next)
  Box(Modifier.fillMaxWidth().height(height).then(if (layout.isTv) Modifier else Modifier.swipes(featured::move)).keepsSideways().padding(start = EdgeH, end = EdgeH, bottom = 24.dp)) {
    Column(Modifier.align(Alignment.BottomStart).widthIn(max = 440.dp)) {
      val info = movies[film.infoKey]
      val (name, year) = nameAndYear(film, info)
      MorphText(name, Type.fitting(name, Type.Hero), maxLines = 2)
      MorphText(listOfNotNull(year, info?.stars, home.all.source(film), film.details).joinToString(" · "), Type.Meta, Modifier.padding(top = 8.dp), Quiet)
      // Too long for that.
      if (!layout.isLow) AnimatedContent(info?.description.orEmpty(), transitionSpec = { changing() }, contentAlignment = Alignment.BottomStart, label = "description") {
        if (it.isNotEmpty()) Text(it, Modifier.padding(top = 8.dp).widthIn(max = 400.dp), style = Type.Body, maxLines = 3, overflow = TextOverflow.Ellipsis)
      }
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
    } else if (featured.films.size > 1) Row(
      Modifier.align(Alignment.BottomEnd).onFocusChanged { isChoosing = it.hasFocus }.onPreviewKeyEvent {
        // After the last one it begins again.
        val isPastLast = it.key == Key.DirectionRight && isChoosing && featured.index == featured.films.lastIndex
        if (isPastLast && it.type == KeyEventType.KeyDown) next()
        isPastLast
      },
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      featured.films.forEach { key(it.id) { Thumb(it, featured, movies[it.infoKey]?.poster, nameAndYear(it, movies[it.infoKey]).first, { actions.onFilm(it) }, focus, Modifier.focusRequester(thumbs.getValue(it.id))) } }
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
private fun Thumb(film: Video, featured: Featured, poster: String?, name: String, onOpen: () -> Unit, focus: FocusMemory, modifier: Modifier) {
  val corner = 10.dp
  val shape = RoundedCornerShape(corner)
  val isCurrent = featured.current?.id == film.id
  Pressable(
    { if (isCurrent) onOpen() else featured.show(film) }, modifier.size(50.dp, 75.dp).remembered(focus, "thumb|${film.id}").onFocusChanged { if (it.isFocused) featured.show(film) },
    shape, rest = null, lift = 1.18f, label = name,
  ) {
    val art = LocalContext.current.app.art
    val upright by produceState(poster?.let { art.cached(it, ArtSize.POSTER) }, poster) { if (value == null && poster != null) value = art.load(poster, ArtSize.POSTER) }
    // The one of the background is large enough to see already, and only stands in where there is no poster.
    val picture = upright ?: featured.picture(film) ?: return@Pressable
    Image(
      remember(picture) { picture.asImageBitmap() }, null,
      // The shadow lifts it off the picture of the film behind it.
      Modifier.fillMaxSize().shadow(8.dp, shape, clip = true, ambientColor = Color.Black, spotColor = Color.Black)
        .then(if (isCurrent) Modifier.elapsedBorder(featured, corner) else Modifier.drawWithContent {
          drawContent()
          drawRect(Night.copy(alpha = 0.34f))
        }),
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
    Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp, Alignment.End), Alignment.CenterVertically) {
      // As much room as it needs, but never that of the picture.
      Box(Modifier.weight(1f, fill = false)) { News(news, actions.onRefresh, isShort = layout.width < 880.dp) }
      ViewerButton(actions.onAccount)
    }
  }
}

/** Says where the videos come from or what is wrong there, and looks again when pressed. */
@Composable
fun News(news: SourceNews, onRefresh: () -> Unit, isShort: Boolean) {
  Pressable(onRefresh, Modifier.height(44.dp).then(if (isShort) Modifier.width(44.dp) else Modifier.padding(start = 16.dp)), rest = Panel.Button, label = "${news.text}. Look again") {
    val ink = LocalContentColor.current
    val color = if (news.isProblem && ink == Ink) Alarm else ink
    val sign: @Composable () -> Unit = { if (news.isBusy) Waiting(dot = 5.dp) else Icon(if (news.isProblem) Icons.Alert else Icons.Refresh, null, Modifier.size(18.dp), tint = color) }
    if (isShort) sign() else Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
      // The whole sentence only fits on one line from the width of a TV on.
      val text = if (news.isProblem || news.isBusy && LocalLayout.current.width < 960.dp) news.short else news.text
      Text(text, Modifier.weight(1f, fill = false), style = Type.balanced(Type.Note).copy(fontWeight = FontWeight.SemiBold), color = color, textAlign = TextAlign.End, maxLines = if (news.isBusy || news.isProblem) 1 else 2, overflow = TextOverflow.Ellipsis)
      sign()
    }
  }
}

/** [icon] is shown instead of the name. Material shows both, always with [sign]. */
class Tab(val name: String, val icon: ImageVector?, val isCurrent: Boolean, val sign: ImageVector, val onClick: () -> Unit)

/** The places to go in Material, on the left of everything. Going right leads back to where the viewer was, see [onBack]. */
@Composable
private fun Rail(tabs: List<Tab>, modifier: Modifier, self: FocusRequester, onBack: () -> Unit) {
  val layout = LocalLayout.current
  val current = remember { FocusRequester() }
  Column(
    modifier.fillMaxHeight().background(Night).padding(top = EdgeTop, bottom = EdgeBottom, end = 8.dp)
      .focusRequester(self)
      .focusProperties {
        onEnter = { current.requestFocus() }
        onExit = {
          if (requestedFocusDirection == FocusDirection.Right) onBack()
          else if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down || requestedFocusDirection == FocusDirection.Left) cancelFocusChange()
        }
      }
      .focusGroup()
      // For a low screen or large letters.
      .verticalScroll(rememberScrollState()),
    Arrangement.spacedBy(if (layout.isLow) 10.dp else 16.dp, Alignment.CenterVertically), Alignment.End,
  ) {
    tabs.forEach { tab ->
      val events = remember { MutableInteractionSource() }
      val isFocused by events.collectIsFocusedAsState()
      val isPressed by events.collectIsPressedAsState()
      val change = animateFloatAsState(if (isFocused || isPressed) 1f else 0f, bouncing(), label = "shape")
      Column(
        Modifier.width(60.dp).then(if (tab.isCurrent) Modifier.focusRequester(current) else Modifier).clickable(events, indication = null, role = Role.Tab, onClick = tab.onClick).semantics {
          selected = tab.isCurrent
          if (layout.isLow) contentDescription = tab.name
        },
        Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
      ) {
        val color = if (isFocused) Lit else if (tab.isCurrent) Warm.Chosen else Color.Transparent
        Box(
          Modifier.size(56.dp, 32.dp).graphicsLayer {
            scaleX = 1f + 0.08f * change.value
            scaleY = 1f + 0.08f * change.value
          }.drawBehind { drawPath(Path().apply { addRoundRect(morphed(CircleShape, 12.dp, change.value)) }, color) },
          contentAlignment = Alignment.Center,
        ) { Icon(tab.sign, null, Modifier.size(22.dp), tint = if (isFocused) OnLit else Ink) }
        // On a phone on its side there is only room for the signs.
        if (!layout.isLow) Text(tab.name, style = Type.Tab, color = if (isFocused || tab.isCurrent) Ink else Quiet, maxLines = 1)
      }
    }
  }
}

/**
 * The newest films side by side in Material, one of them large and the next one half open. For a remote it is one thing:
 * left and right change the film, and OK goes on with it or opens its page.
 */
@Composable
private fun Carousel(home: HomeContent, featured: Featured, actions: HomeActions, focus: FocusMemory, first: FocusRequester, isFar: () -> Boolean) {
  val film = featured.current ?: return
  val movies = LocalMovies.current
  val layout = LocalLayout.current
  val rail = LocalRail.current
  // Whoever has gone to a film with the remote must not lose it.
  var isChoosing by remember { mutableStateOf(false) }
  AutoAdvance(featured, isFar() || isChoosing) { featured.move(1) }
  val left = home.films.progress(film, home.progress)?.takeIf { it.isResumable }?.status()
  val events = remember { MutableInteractionSource() }
  val isFocused by events.collectIsFocusedAsState()
  val light = animateFloatAsState(if (isFocused) 1f else 0f, tween(120), label = "light")
  val change = animateFloatAsState(if (isFocused) 1f else 0f, bouncing(), label = "shape")
  val name = nameAndYear(film, movies[film.infoKey]).first
  val films = featured.films
  val total = layout.width - layout.edgeH * 2
  val gap = 8.dp
  val small = if (total < 600.dp) 28.dp else 40.dp
  val half = if (films.size < 2) 0.dp else if (total < 600.dp) 80.dp else 140.dp
  val large = total - half - small * (films.size - 2).coerceAtLeast(0) - gap * (films.size - 1)
  val next = if (featured.index < films.lastIndex) featured.index + 1 else films.lastIndex - 1
  Row(
    Modifier.padding(top = 16.dp).fillMaxWidth().height((layout.height * 0.42f).coerceIn(190.dp, 320.dp))
      .then(if (layout.isTv) Modifier else Modifier.swipes(featured::move))
      .onKeyEvent { event ->
        val by = when (event.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> return@onKeyEvent false }
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent true
        if (featured.index + by in films.indices) {
          isChoosing = true
          featured.move(by)
        } else if (by < 0) rail?.requestFocus()
        true
      }
      .onFocusChanged { if (!it.hasFocus) isChoosing = false }
      .focusRequester(first).remembered(focus, "play")
      .clickable(events, indication = null, role = Role.Button) { if (left != null) actions.onVideo(home.best(film)) else actions.onFilm(film) }
      .semantics {
        contentDescription = "$name. ${if (left != null) "Resume, $left" else "Details"}"
        if (films.size > 1) customActions = listOf(
          CustomAccessibilityAction("Next film") { featured.move(1); true },
          CustomAccessibilityAction("Previous film") { featured.move(-1); true },
        )
      },
    Arrangement.spacedBy(gap),
  ) {
    films.forEachIndexed { index, it ->
      val isCurrent = it.id == film.id
      // Only read while measuring. Composing all films anew for every frame is too much for a slow TV.
      val width = animateDpAsState(if (isCurrent) large else if (index == next) half else small, settling(), label = "width")
      val corner = RoundedCornerShape(if (isCurrent) 28.dp else 20.dp)
      Box(
        Modifier.layout { measurable, constraints ->
          val now = width.value.roundToPx().coerceAtLeast(0)
          val card = measurable.measure(constraints.copy(minWidth = now, maxWidth = now))
          layout(now, card.height) { card.place(0, 0) }
        }.fillMaxHeight().zIndex(if (isCurrent) 1f else 0f)
          .drawBehind { if (isCurrent) drawRing(morphed(corner, 40.dp, change.value), light.value) }
          .graphicsLayer {
            shape = RoundedCornerShape(if (isCurrent) lerp(28.dp, 40.dp, change.value).coerceAtLeast(0.dp) else 20.dp)
            clip = true
          }
          .background(Warm.Raised)
          // A remote never gets here.
          .then(if (isCurrent) Modifier else Modifier.pointerInput(it.id) { detectTapGestures { _ -> featured.show(it) } }),
      ) {
        val picture = featured.picture(it)
        if (picture != null) FullPicture(remember(picture) { picture.asImageBitmap() })
        if (isCurrent) Feature(it, home, featured, left, Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(large))
      }
    }
  }
}

/** What there is to say about the large film of the [Carousel]. */
@Composable
private fun Feature(film: Video, home: HomeContent, featured: Featured, left: String?, modifier: Modifier) {
  val info = LocalMovies.current[film.infoKey]
  val (name, year) = nameAndYear(film, info)
  val layout = LocalLayout.current
  Box(modifier.fillMaxHeight().clearAndSetSemantics {}.background(Brush.horizontalGradient(0f to Night.copy(alpha = 0.88f), 0.48f to Night.copy(alpha = 0.55f), 0.82f to Color.Transparent))) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(280, delayMillis = 70)) }
    Column(Modifier.graphicsLayer {
      alpha = shown.value
      translationY = (1 - shown.value) * 10.dp.toPx()
    }.fillMaxHeight().padding(horizontal = 24.dp, vertical = 20.dp).fillMaxWidth(0.72f)) {
      Text(name, style = Type.Title, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(listOfNotNull(year, info?.stars, home.all.source(film), film.details).joinToString(" · "), Modifier.padding(top = 6.dp), style = Type.Note.copy(fontWeight = FontWeight.SemiBold), color = Color(0xFFFFDEA6), maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (!info?.description.isNullOrEmpty() && !layout.isLow) Text(info.description, Modifier.padding(top = 6.dp).weight(1f, fill = false), style = Type.Note, maxLines = 3, overflow = TextOverflow.Ellipsis)
      Spacer(Modifier.weight(1f))
      Row(Modifier.padding(top = 8.dp).height(40.dp).background(Lit, CircleShape).padding(start = 14.dp, end = 20.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        if (left != null) Icon(Icons.Play, null, Modifier.size(20.dp), tint = OnLit)
        Text(if (left != null) "Resume, $left" else "Details", style = Type.Button, color = OnLit, maxLines = 1)
      }
    }
    if (featured.films.size > 1) Box(Modifier.align(Alignment.BottomEnd).padding(28.dp).size(64.dp, 4.dp).drawBehind { drawElapsed(featured, isCurrent = true, Offset.Zero, size) })
  }
}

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
