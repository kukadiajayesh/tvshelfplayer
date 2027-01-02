package com.tv.shelf.player.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.photos.Album
import com.tv.shelf.player.photos.Drift
import com.tv.shelf.player.photos.PICKED_SHARE
import com.tv.shelf.player.photos.Photo
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

fun photoCount(count: Int) = if (count == 1) "1 photo" else "$count photos"

@Composable
internal fun rememberPhoto(photo: Photo): Bitmap? {
  val loader = LocalContext.current.app.gallery.loader
  val picture by produceState(loader.cached(photo), photo) { value = loader.cached(photo) ?: loader.load(photo) }
  return picture
}

/** All albums: every folder with photos in it, on any PC. */
@Composable
fun GalleryScreen(onAlbum: (Album) -> Unit, onGoogle: () -> Unit) {
  val gallery = LocalContext.current.app.gallery
  val state by gallery.state.collectAsStateWithLifecycle()
  val layout = LocalLayout.current
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { gallery.refreshIfStale() } }
  val grid = rememberLazyGridState()
  val several = remember(state.albums) { state.albums.map { it.share }.distinct().size > 1 }
  var last by rememberSaveable { mutableStateOf<String?>(null) }
  val first = remember { FocusRequester() }
  val button = remember { FocusRequester() }
  val needsFocus = rememberNeedsFocus()
  // The first albums arrive one after the other. The selection goes to the first of them, and stays there.
  LaunchedEffect(state.albums.isEmpty()) {
    withFrameNanos {}
    if (needsFocus()) runCatching { (if (state.albums.isEmpty()) button else first).requestFocus() }
  }
  val start = state.albums.firstOrNull { it.id == last } ?: state.albums.firstOrNull()

  AmbientBackground()
  Box(Modifier.fillMaxSize()) {
    LazyVerticalGrid(
      GridCells.Fixed(layout.columns), Modifier.fillMaxSize(), grid,
      contentPadding = PaddingValues(start = EdgeH, end = EdgeH, top = EdgeTop + if (layout.isNarrow) 64.dp else 0.dp, bottom = EdgeBottom),
      horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
      item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
        Column {
          Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Photos", style = Type.Page)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
              if (state.isLooking) Waiting(dot = 7.dp)
              if (!layout.isNarrow) PillButton("Google Photos", onGoogle, Modifier.focusRequester(button), icon = Icons.Cloud)
              RoundButton(Icons.Refresh, "Look for new photos", { gallery.refresh() })
            }
          }
          val note = when {
            state.albums.isNotEmpty() -> "${if (state.albums.size == 1) "1 album" else "${state.albums.size} albums"}, ${photoCount(state.albums.sumOf { it.photos.size })}"
            state.isLooking -> "Looking for photos on your PC…"
            state.silent.isEmpty() && state.refused.isEmpty() -> "No photos yet. They come from the Downloads, Pictures, Photos and DCIM folders of the drives your PC shares."
            else -> null
          }
          if (note != null) Text(note, Modifier.padding(top = 4.dp), style = Type.Body, color = Quiet)
          if (state.silent.isNotEmpty()) Text("${state.silent.joinToString(" and ")} did not answer. Check that the PC is awake and on the same network.", Modifier.padding(top = 4.dp), style = Type.Body, color = Alarm)
          if (state.refused.isNotEmpty()) Text("${state.refused.joinToString(" and ")} did not let the app in. Check the password in Settings, and what is shared on the PC.", Modifier.padding(top = 4.dp), style = Type.Body, color = Alarm)
          if (layout.isNarrow) PillButton("Google Photos", onGoogle, Modifier.padding(top = 12.dp).focusRequester(button), icon = Icons.Cloud, height = 44.dp)
        }
      }
      itemsIndexed(state.albums, key = { _, it -> it.id }) { _, album ->
        PictureCard(
          album.name, if (several && album.share != PICKED_SHARE) "${photoCount(album.photos.size)} · ${album.place.substringBefore('\\')}" else photoCount(album.photos.size),
          rememberPhoto(album.photos.first()), { last = album.id; onAlbum(album) }, if (album.id == start?.id) Modifier.focusRequester(first) else Modifier, isStack = true,
        )
      }
    }
    TopEdge(grid.canScrollBackward)
    if (layout.isNarrow) BackButton(Modifier.align(Alignment.TopStart))
  }
}

/** The photos of one album. One that is opened fills the screen, and the others can be reached from there. */
@Composable
fun AlbumScreen(album: Album) {
  var shown by rememberSaveable { mutableStateOf<Int?>(null) }
  /** Where the viewer was last, in the grid or up close. */
  var last by rememberSaveable { mutableIntStateOf(0) }
  val layout = LocalLayout.current
  val columns = if (layout.isNarrow) 2 else layout.columns
  val gap = if (layout.isNarrow) 8.dp else 16.dp
  val loader = LocalContext.current.app.gallery.loader
  val grid = rememberLazyStaggeredGridState()
  // Photos may have gone since.
  last = last.coerceIn(0, album.photos.lastIndex)
  val open = shown
  if (open != null) {
    BackHandler { shown = null }
    PhotoViewer(album, open.coerceAtMost(album.photos.lastIndex), onShown = { last = it }, onClose = { shown = null })
    return
  }
  val focus = remember { FocusRequester() }
  val needsFocus = rememberNeedsFocus()
  LaunchedEffect(Unit) {
    // It may be far from the one that was opened. The title is the first item.
    if (grid.layoutInfo.visibleItemsInfo.none { it.index == last + 1 }) grid.scrollToItem((last + 1 - columns).coerceAtLeast(0))
    withFrameNanos {}
    if (needsFocus()) runCatching { focus.requestFocus() }
  }
  AmbientBackground()
  Box(Modifier.fillMaxSize()) {
    LazyVerticalStaggeredGrid(
      StaggeredGridCells.Fixed(columns), Modifier.fillMaxSize(), grid,
      contentPadding = PaddingValues(start = EdgeH, end = EdgeH, top = EdgeTop + if (layout.isNarrow) 64.dp else 0.dp, bottom = EdgeBottom),
      horizontalArrangement = Arrangement.spacedBy(gap), verticalItemSpacing = gap,
    ) {
      item(key = "title", span = StaggeredGridItemSpan.FullLine) {
        Column(Modifier.padding(bottom = 8.dp)) {
          Text(album.name, style = Type.fitting(album.name, Type.Page), maxLines = 2, overflow = TextOverflow.Ellipsis)
          Text(if (album.share == PICKED_SHARE) photoCount(album.photos.size) else breakable("${photoCount(album.photos.size)}, in ${album.place}"), Modifier.padding(top = 4.dp), style = Type.Note, color = Quiet)
        }
      }
      itemsIndexed(album.photos, key = { _, it -> it.id }) { index, photo ->
        val picture = rememberPhoto(photo)
        // As the photo is, but nothing longer than a screen or flatter than a line of text. Until it is there nobody knows.
        val shape = picture?.let { it.width.toFloat() / it.height } ?: loader.shape(photo) ?: (4f / 3)
        PictureCard(
          photo.name, "photo ${index + 1} of ${album.photos.size}", picture, { last = index; shown = index },
          if (index == last) Modifier.focusRequester(focus) else Modifier, aspect = shape.coerceIn(0.56f, 2.4f), hasText = false,
        )
      }
    }
    TopEdge(grid.canScrollBackward)
    if (layout.isNarrow) BackButton(Modifier.align(Alignment.TopStart))
  }
}

private const val SLIDE_MS = 5_000L
private const val INFO_MS = 3_500L
/** What shows how long it is until the next photo. */
private val RING = 28.dp

/** How much of its time the photo on [page] has had, from 0 to 1. Only read while drawing. */
private class SlideClock {
  private var page by mutableIntStateOf(-1)
  private var elapsed by mutableFloatStateOf(0f)
  fun of(page: Int) = if (page == this.page) elapsed else 0f
  fun set(page: Int, elapsed: Float) {
    this.page = page
    this.elapsed = elapsed
  }
}

/**
 * One photo over the whole screen. Left and right go to the others, OK starts and stops a slideshow, and up and down show
 * what it is. With a finger: swipe, tap for the buttons, and pinch or tap twice to see more of it.
 */
@Composable
internal fun PhotoViewer(album: Album, start: Int, onShown: (Int) -> Unit, onClose: () -> Unit) {
  val pager = rememberPagerState(start) { album.photos.size }
  val scope = rememberCoroutineScope()
  val layout = LocalLayout.current
  var isPlaying by rememberSaveable { mutableStateOf(false) }
  /** Counts up whenever the viewer does something that should bring up the words. */
  var asked by remember { mutableIntStateOf(1) }
  var hasInfo by remember { mutableStateOf(true) }
  var zoom by remember { mutableFloatStateOf(1f) }
  var pan by remember { mutableStateOf(Offset.Zero) }
  val clock = remember { SlideClock() }
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
  LaunchedEffect(pager.currentPage) {
    onShown(pager.currentPage)
    zoom = 1f
    pan = Offset.Zero
  }
  LaunchedEffect(asked) {
    if (asked == 0) return@LaunchedEffect
    hasInfo = true
    delay(INFO_MS)
    hasInfo = false
  }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  // The time starts again with every photo, also when the viewer has gone on.
  if (isPlaying && album.photos.size > 1) LaunchedEffect(pager.settledPage, zoom > 1f) {
    val page = pager.settledPage
    clock.set(page, 0f)
    if (zoom > 1f) return@LaunchedEffect
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      // Again if the viewer stopped it halfway: then the photo is still the same.
      while (true) {
        // Not an animation: that would take no time at all for somebody who has switched those off.
        val begin = withFrameMillis { it }
        do {
          val elapsed = (withFrameMillis { it } - begin).toFloat() / SLIDE_MS
          clock.set(page, elapsed.coerceAtMost(1f))
        } while (elapsed < 1f)
        val next = (page + 1) % album.photos.size
        // Back to the first one without running past all the others.
        scope.launch { if (next == 0) pager.scrollToPage(0) else pager.animateScrollToPage(next, animationSpec = tween(700)) }.join()
      }
    }
  }
  val view = LocalView.current
  DisposableEffect(isPlaying) {
    view.keepScreenOn = isPlaying
    onDispose { view.keepScreenOn = false }
  }
  fun play() {
    isPlaying = !isPlaying && album.photos.size > 1
    asked++
  }
  fun go(by: Int, isHeld: Boolean) {
    val to = pager.targetPage + by
    if (to !in album.photos.indices) return
    // Held down it goes through them quickly.
    scope.launch { if (isHeld) pager.scrollToPage(to) else pager.animateScrollToPage(to, animationSpec = settling()) }
  }

  Box(
    Modifier.fillMaxSize().background(Color.Black)
      .onKeyEvent { event ->
        val isDown = event.type == KeyEventType.KeyDown
        when (event.key) {
          Key.DirectionLeft -> if (isDown) go(-1, event.nativeKeyEvent.repeatCount > 0)
          Key.DirectionRight -> if (isDown) go(1, event.nativeKeyEvent.repeatCount > 0)
          Key.DirectionUp, Key.DirectionDown -> if (isDown) asked++
          Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause, Key.Spacebar -> if (isDown && event.nativeKeyEvent.repeatCount == 0) play()
          else -> return@onKeyEvent false
        }
        true
      }
      .focusRequester(focus).focusable()
      .semantics { contentDescription = "Photo ${pager.currentPage + 1} of ${album.photos.size}" },
  ) {
    HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, userScrollEnabled = zoom == 1f, key = { album.photos[it].id }) { page ->
      val isCurrent = page == pager.currentPage
      // Slowly out of its place and back into it, when the slideshow starts and stops.
      val drifting = animateFloatAsState(if (isPlaying && album.photos.size > 1 && zoom == 1f && ValueAnimator.areAnimatorsEnabled()) 1f else 0f, tween(900), label = "drift")
      Box(
        // What moves must not reach over the edge onto the next photo.
        Modifier.fillMaxSize().clipToBounds()
          .pointerInput(Unit) {
            detectTapGestures(
              onTap = { if (hasInfo) hasInfo = false else asked++ },
              onDoubleTap = { at ->
                if (zoom > 1f) {
                  zoom = 1f
                  pan = Offset.Zero
                } else {
                  zoom = 2.5f
                  // What was tapped comes to the middle.
                  pan = Offset((size.width / 2f - at.x) * 1.5f, (size.height / 2f - at.y) * 1.5f)
                }
              },
            )
          }
          .pointerInput(Unit) {
            awaitEachGesture {
              awaitFirstDown(requireUnconsumed = false)
              do {
                val event = awaitPointerEvent()
                val isPinch = event.changes.count { it.pressed } > 1
                if (isPinch || zoom > 1f) {
                  zoom = (zoom * event.calculateZoom()).coerceIn(1f, 5f)
                  val far = Offset(size.width * (zoom - 1) / 2, size.height * (zoom - 1) / 2)
                  val moved = pan + event.calculatePan()
                  pan = Offset(moved.x.coerceIn(-far.x, far.x), moved.y.coerceIn(-far.y, far.y))
                  event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
              } while (event.changes.any { it.pressed })
            }
          }
          .graphicsLayer {
            if (!isCurrent) return@graphicsLayer
            scaleX = zoom
            scaleY = zoom
            translationX = pan.x
            translationY = pan.y
          },
        contentAlignment = Alignment.Center,
      ) { LargePhoto(album.photos[page], { clock.of(page) }, { drifting.value }) }
    }
    // Above the words, which come and go.
    if (isPlaying && album.photos.size > 1) Box(
      Modifier.align(Alignment.BottomEnd).padding(end = layout.edgeRight, bottom = EdgeBottom).size(RING).zIndex(1f).drawBehind {
        // Can also be seen on snow.
        drawCircle(Color.Black.copy(alpha = 0.35f))
        val line = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
        val inset = 5.dp.toPx()
        val room = Size(size.width - 2 * inset, size.height - 2 * inset)
        drawArc(Color.White.copy(alpha = 0.35f), 0f, 360f, useCenter = false, Offset(inset, inset), room, style = line)
        drawArc(Color.White, -90f, 360f * clock.of(pager.settledPage), useCenter = false, Offset(inset, inset), room, style = line)
      },
    )
    AnimatedVisibility(hasInfo, enter = fadeIn(tween(200)), exit = fadeOut(tween(300))) { Info(album, pager.currentPage, isPlaying, ::play, onClose) }
  }
}

/** [time] and [drifting], both from 0 to 1, are for the slideshow: how far along its way the photo is, and how much it is on the way at all. */
@Composable
private fun BoxScope.LargePhoto(photo: Photo, time: () -> Float, drifting: () -> Float) {
  val drift = remember(photo) { Drift() }
  val loader = LocalContext.current.app.gallery.loader
  val screen = LocalView.current.resources.displayMetrics
  var hasFailed by remember(photo) { mutableStateOf(false) }
  // Until then the small one, if there is one. Fetching it now would only slow down the large one.
  val small = remember(photo) { loader.cached(photo) }
  val large by produceState<Bitmap?>(null, photo, screen.widthPixels) {
    value = loader.loadLarge(photo, screen.widthPixels, screen.heightPixels)
    hasFailed = value == null
  }
  val picture = large ?: small
  if (picture != null) Image(
    remember(picture) { picture.asImageBitmap() }, null,
    Modifier.fillMaxSize().graphicsLayer {
      val much = drifting()
      if (much == 0f || size.minDimension <= 0f) return@graphicsLayer
      val fit = minOf(size.width / picture.width, size.height / picture.height)
      val place = drift.at(time(), picture.width * fit, picture.height * fit, size.width, size.height)
      scaleX = lerp(1f, place.scale, much)
      scaleY = scaleX
      translationX = place.x * much
      translationY = place.y * much
    },
    contentScale = ContentScale.Fit,
  )
  else if (hasFailed) Text("${photo.name} can't be shown.", Modifier.padding(horizontal = EdgeH), style = Type.Body, color = Color.White)
  else Waiting()
}

@Composable
private fun Info(album: Album, index: Int, isPlaying: Boolean, onPlay: () -> Unit, onClose: () -> Unit) {
  // The album may have become shorter just now.
  val photo = album.photos.getOrNull(index) ?: return
  val layout = LocalLayout.current
  Box(Modifier.fillMaxSize()) {
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)))).padding(start = EdgeH, end = EdgeH, top = 60.dp, bottom = EdgeBottom)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
          Text(photo.name, style = Type.Row, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
          val date = if (photo.modifiedMillis > 0) DateFormat.getDateInstance(DateFormat.LONG).format(Date(photo.modifiedMillis)) else null
          Text(listOfNotNull("${index + 1} of ${album.photos.size}", date).joinToString(" · "), Modifier.padding(top = 3.dp), style = Type.Note, color = Color.White.copy(alpha = 0.84f))
        }
        if (layout.isTv) Text(if (album.photos.size < 2) "" else if (isPlaying) "OK stops the slideshow" else "OK starts a slideshow", Modifier.padding(end = if (isPlaying) RING else 0.dp), style = Type.Note, color = Color.White.copy(alpha = 0.84f))
      }
    }
    // With a remote there is nothing to select here.
    if (!layout.isTv) {
      RoundButton(Icons.Back, "Back", onClose, Modifier.padding(start = EdgeH, top = EdgeTop), size = 48.dp, iconSize = 24.dp)
      if (album.photos.size > 1) RoundButton(if (isPlaying) Icons.Pause else Icons.Play, if (isPlaying) "Stop the slideshow" else "Start a slideshow", onPlay, Modifier.align(Alignment.TopEnd).padding(end = layout.edgeRight, top = EdgeTop), size = 48.dp, iconSize = 24.dp)
    }
  }
}
