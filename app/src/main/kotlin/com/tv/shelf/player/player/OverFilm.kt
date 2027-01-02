package com.tv.shelf.player.player

import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.DefaultTrackNameProvider
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.ArtSize
import com.tv.shelf.player.ui.ButtonHeight
import com.tv.shelf.player.ui.Choice
import com.tv.shelf.player.ui.EdgeBottom
import com.tv.shelf.player.ui.EdgeH
import com.tv.shelf.player.ui.EdgeTop
import com.tv.shelf.player.ui.FilmStill
import com.tv.shelf.player.ui.FocusFirst
import com.tv.shelf.player.ui.FullPicture
import com.tv.shelf.player.ui.Icons
import com.tv.shelf.player.ui.Ink
import com.tv.shelf.player.ui.Lit
import com.tv.shelf.player.ui.LocalCanFrost
import com.tv.shelf.player.ui.LocalFilmStill
import com.tv.shelf.player.ui.LocalLayout
import com.tv.shelf.player.ui.Look
import com.tv.shelf.player.ui.Menu
import com.tv.shelf.player.ui.OnLit
import com.tv.shelf.player.ui.Panel
import com.tv.shelf.player.ui.PillButton
import com.tv.shelf.player.ui.Pressable
import com.tv.shelf.player.ui.RoundButton
import com.tv.shelf.player.ui.Type
import com.tv.shelf.player.ui.blur
import com.tv.shelf.player.ui.drawRing
import com.tv.shelf.player.ui.drawWave
import com.tv.shelf.player.ui.formatTime
import com.tv.shelf.player.ui.keepsSideways
import com.tv.shelf.player.ui.panel
import com.tv.shelf.player.ui.settling
import com.tv.shelf.player.ui.shadeOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val HIDE_AFTER_MS = 4_000L
private val BUTTON_SIZE = 52.dp

/** The video that plays after this one, while the viewer can still decide against it. */
class Upcoming(val kind: String, val name: String, val about: String, val video: Video, val backdrop: String?, val seconds: Int, val onPlay: () -> Unit, val onStop: () -> Unit, stop: String) {
  /** What [onStop] does, for its button. */
  var stop by mutableStateOf(stop)
}

/** What there is on the screen besides the film. */
class OverFilm {
  var player by mutableStateOf<Player?>(null)
  var name by mutableStateOf("")
  /** What it belongs to, such as the show and season. */
  var about by mutableStateOf("")
  var message by mutableStateOf<String?>(null)
  var next by mutableStateOf<Upcoming?>(null)
  var secondsLeft by mutableIntStateOf(0)
  /** Where the viewer is skipping to, until the player goes there. */
  var skippingTo by mutableStateOf<Long?>(null)
  /** What the viewer can skip now. */
  var offer by mutableStateOf<SkipOffer?>(null)
  /** Where on the screen the button for it is. */
  var offerPlace = Rect.Zero
  /** For a moment after each skip, while the controls are closed. */
  var skip by mutableStateOf<Skip?>(null)
  val size = FilmSize()
  var decoding by mutableStateOf(Decoding.Automatic)
  /** Whether the film plays in Dolby Vision. Null if there is no choice. */
  var isDolbyVision by mutableStateOf<Boolean?>(null)
  /** What it is without Dolby Vision, as far as the file says. */
  var plainHdr = "HDR10"
  /** The button was pressed for this one, which is not in use yet. */
  var nextDecoding by mutableStateOf<Decoding?>(null)
  /** Then there is nothing to see but the controls, so they stay. */
  var isSound = false
  val decoders = DecodersInUse()
  /** Where on the screen the controls begin, in pixels from the top. */
  internal var controlsTop by mutableFloatStateOf(0f)

  var isOpen by mutableStateOf(false)
    private set
  internal var touches by mutableIntStateOf(0)
    private set

  fun open() {
    isOpen = true
    touches++
  }
  fun close() { isOpen = false }
  /** The viewer is doing something, so the controls stay. */
  fun stay() { touches++ }
}

/** Where a skip without the controls has led to, in a video of that length. */
class Skip(val position: Long, val duration: Long)

/** A part that is skipped after [waitMs], or only if the viewer wants to when that is null. */
class SkipOffer(val name: String, val part: Part, val waitMs: Long?)

/** The picture of what comes next, behind the film that is stepping aside. */
@Composable
fun BehindFilm(state: OverFilm) {
  val next = state.next ?: return
  val app = LocalContext.current.app
  // Taking a new still now would get in the way of the video that is about to start.
  val picture by produceState<Bitmap?>(null, next) { value = next.backdrop?.let { app.art.load(it, ArtSize.SLIDE) } ?: app.thumbnails.saved(next.video) }
  Box(Modifier.fillMaxSize()) {
    picture?.let { FullPicture(remember(it) { it.asImageBitmap() }) }
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to shadeOf(0.88f), 0.46f to shadeOf(0.58f), 0.8f to shadeOf(0.15f))))
  }
}

/**
 * Everything over the film: the controls, short messages, and what comes next.
 * [onStep] goes to the next video with 1, and to the one before with -1.
 * [onAside] moves the film: 0 fills the screen, 1 leaves room for what comes next.
 * [onSubtitles] lifts the subtitles, from 0 where they belong to 1 above the controls, which begin at the height given.
 * [onZoom] makes the film larger than fits on the screen.
 * [still] takes a small picture of the film as it is now, if that is possible.
 */
@Composable
fun OverFilmScreen(state: OverFilm, onSkip: (direction: Int, repeatCount: Int) -> Unit, onStep: (direction: Int) -> Unit, onDecoding: (Decoding) -> Unit, onNextDecoding: () -> Unit, onDolbyVision: (Boolean) -> Unit, onSay: (String) -> Unit, onSkipPart: () -> Unit, onAside: (Float) -> Unit, onSubtitles: (lift: Float, controlsTop: Float) -> Unit, onZoom: (Float) -> Unit, still: suspend () -> FilmShot?) {
  val aside = animateFloatAsState(if (state.next != null) 1f else 0f, settling(), label = "aside").value
  SideEffect { onAside(aside) }
  // In the corner all of it should be seen.
  val zoom = animateFloatAsState(if (state.next != null) 1f else state.size.zoom, settling(), label = "zoom").value
  SideEffect { onZoom(zoom) }
  val lift = animateFloatAsState(if ((state.isOpen || state.skip != null) && state.next == null && state.controlsTop > 0f) 1f else 0f, settling(), label = "subtitles").value
  val controlsTop = state.controlsTop
  SideEffect { onSubtitles(lift, controlsTop) }
  val film = remember { mutableStateOf<FilmStill?>(null) }
  if (LocalCanFrost.current) LaunchedEffect(state.isOpen && state.next == null) {
    if (state.isOpen && state.next == null) watchFilm(still) { film.value = it }
    else {
      // The controls are still fading out.
      delay(300)
      film.value = null
    }
  }
  CompositionLocalProvider(LocalFilmStill provides film) { Box(Modifier.fillMaxSize()) {
    val player = state.player
    if (player != null && state.next == null) {
      fun toggle() = if (state.isOpen) state.close() else state.open()
      Box(
        Modifier.fillMaxSize().pointerInput(state) { detectTapGestures { toggle() } }.semantics {
          contentDescription = if (state.isOpen) "Hide player controls" else "Show player controls"
          onClick { toggle(); true }
        }
      )
      AnimatedVisibility(state.isOpen, enter = fadeIn(tween(180)), exit = fadeOut(tween(220))) { Controls(state, player, onSkip, onStep, onDecoding, onNextDecoding, onDolbyVision, onSay) }
      AnimatedVisibility(state.skip != null && !state.isOpen, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(120)), exit = fadeOut(tween(220))) { SkipBar(state) }
      AnimatedVisibility(state.offer != null && !state.isOpen && state.skip == null, Modifier.align(Alignment.BottomEnd).padding(end = EdgeH, bottom = EdgeBottom + 30.dp), enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) {
        val last = remember { arrayOfNulls<SkipOffer>(1) }
        val offer = state.offer ?: last[0]
        last[0] = offer
        if (offer != null) SkipButton(offer, onSkipPart, Modifier.onGloballyPositioned { state.offerPlace = it.boundsInRoot() })
      }
    }
    AnimatedVisibility(state.next != null, enter = fadeIn(tween(300)), exit = fadeOut(tween(120))) {
      // The last one is still there while it fades out.
      val last = remember { arrayOfNulls<Upcoming>(1) }
      val next = state.next ?: last[0]
      last[0] = next
      if (next != null) NextUp(next, state.secondsLeft)
    }
    Message(state.message, isBelowButtons = state.isOpen)
  } }
}

/** A small still of the film, and where on the screen the film is. */
class FilmShot(val picture: Bitmap, val place: Rect)

/** Takes stills one after the other and hands them on out of focus. Gives up where the device only returns black. */
private suspend fun watchFilm(still: suspend () -> FilmShot?, onStill: (FilmStill?) -> Unit) {
  var before: IntArray? = null
  var failures = 0
  while (failures < 8) {
    val shot = still()
    val pixels = shot?.picture?.let { picture -> IntArray(picture.width * picture.height).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) } }
    if (shot == null || pixels == null || pixels.all { it and 0xFFFFFF == 0 }) failures++ else {
      if (before == null) Log.i("OverFilm", "The device gives stills of the film")
      failures = 0
      val (width, height) = shot.picture.width to shot.picture.height
      val picture = withContext(Dispatchers.Default) {
        repeat(3) { blur(pixels, width, height, 3) }
        // Halfway from the one before, so that the colors flow instead of jumping.
        before?.takeIf { it.size == pixels.size }?.forEachIndexed { i, old -> pixels[i] = mix(old, pixels[i]) }
        Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
      }
      before = pixels
      onStill(FilmStill(picture, shot.place))
    }
    delay(180)
  }
  Log.i("OverFilm", "No stills of the film on this device")
  onStill(null)
}

/** The color in the middle between two opaque ones. */
internal fun mix(a: Int, b: Int): Int = (0xFF shl 24) or (((a and 0xFEFEFE) ushr 1) + ((b and 0xFEFEFE) ushr 1))

@Composable
private fun BoxScope.Message(text: String?, isBelowButtons: Boolean) {
  val down by animateDpAsState(if (isBelowButtons) ButtonHeight + 14.dp else 0.dp, settling(), label = "message")
  var last by remember { mutableStateOf("") }
  if (text != null) SideEffect { last = text }
  AnimatedVisibility(
    text != null, Modifier.align(Alignment.TopCenter).padding(top = EdgeTop + down, start = EdgeH, end = EdgeH),
    enter = slideInVertically(settling()) { -it / 2 } + scaleIn(settling(), 0.94f) + fadeIn(tween(180)),
    exit = slideOutVertically(settling()) { -it / 2 } + scaleOut(settling(), 0.94f) + fadeOut(tween(180)),
  ) {
    Text(
      text ?: last,
      Modifier.widthIn(max = 600.dp).panel(Panel.OverFilm, RoundedCornerShape(23.dp)).semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 24.dp, vertical = 12.dp),
      style = Type.Button, textAlign = TextAlign.Center,
    )
  }
}

/** Fills up until the part is skipped. OK on a remote control does it at once, and Back or a tap elsewhere keeps the part, see the activity. */
@Composable
private fun SkipButton(offer: SkipOffer, onSkip: () -> Unit, modifier: Modifier) {
  val done = remember(offer) { Animatable(if (offer.waitMs == null) 1f else 0f) }
  LaunchedEffect(offer) { if (offer.waitMs != null) done.animateTo(1f, tween(offer.waitMs.toInt(), easing = LinearEasing)) }
  Box(
    modifier.height(52.dp).clip(CircleShape).background(Lit.copy(alpha = 0.55f)).drawBehind { drawRect(Lit, size = Size(size.width * done.value, size.height)) }
      .pointerInput(offer) { detectTapGestures { onSkip() } }
      .semantics { role = Role.Button; onClick { onSkip(); true } }.padding(horizontal = 28.dp),
    contentAlignment = Alignment.Center,
  ) { Text(offer.name, style = Type.Row, color = OnLit) }
}

/** How far along the film is, for somebody who skips without opening the controls. */
@Composable
private fun SkipBar(state: OverFilm) {
  // The last one is still there while it fades out.
  val last = remember { arrayOfNulls<Skip>(1) }
  val skip = state.skip ?: last[0] ?: return
  last[0] = skip
  val high = with(LocalDensity.current) { 46.dp.toPx() }
  Row(
    Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f))).padding(start = EdgeH, end = EdgeH, top = 90.dp, bottom = EdgeBottom)
      // Of the bar, without the shade, but with the time above it.
      .onGloballyPositioned { state.controlsTop = it.positionInRoot().y - high },
    Arrangement.spacedBy(18.dp), Alignment.CenterVertically,
  ) {
    TimeBar(skip.position, skip.duration, isPlaying = true, {}, { _, _ -> }, {}, {}, Modifier.weight(1f), isOnlyShown = true)
    Text(formatTime(skip.duration), style = Type.Button.copy(fontFeatureSettings = "tnum"))
  }
}

private enum class PlayerMenu { Subtitles, Sound, Picture, Format, Decoder }

@OptIn(UnstableApi::class)
@Composable
private fun Controls(state: OverFilm, player: Player, onSkip: (Int, Int) -> Unit, onStep: (Int) -> Unit, onDecoding: (Decoding) -> Unit, onNextDecoding: () -> Unit, onDolbyVision: (Boolean) -> Unit, onSay: (String) -> Unit) {
  val layout = LocalLayout.current
  // Changes with everything the player reports.
  var news by remember { mutableIntStateOf(0) }
  DisposableEffect(player) {
    val listener = object : Player.Listener { override fun onEvents(player: Player, events: Player.Events) { news++ } }
    player.addListener(listener)
    onDispose { player.removeListener(listener) }
  }
  val current by produceState(player.currentPosition, player, news) {
    while (true) {
      value = player.currentPosition
      delay(250)
    }
  }
  val position = state.skippingTo ?: current
  val isPlaying = remember(news) { player.playWhenReady && player.playbackState != Player.STATE_ENDED }
  val duration = remember(news) { player.duration.takeIf { it != C.TIME_UNSET } ?: 0L }
  val tracks = remember(news) { player.currentTracks }
  val hasNext = remember(news) { player.hasNextMediaItem() }
  var menu by remember { mutableStateOf<PlayerMenu?>(null) }
  var last by remember { mutableStateOf(PlayerMenu.Subtitles) }
  val places = remember { mutableStateMapOf<PlayerMenu, Rect>() }
  val buttons = remember { PlayerMenu.entries.associateWith { FocusRequester() } }
  LaunchedEffect(state.touches, menu, isPlaying) {
    // While the film is paused they stay, until the viewer closes them.
    if (menu != null || state.isSound || !isPlaying) return@LaunchedEffect
    delay(HIDE_AFTER_MS)
    state.close()
  }
  val play = remember { FocusRequester() }
  FocusFirst(play)
  var isSeeking by remember { mutableStateOf(false) }
  val resources = LocalContext.current.resources
  val names = remember(resources) { DefaultTrackNameProvider(resources) }
  fun change(change: TrackSelectionParameters.Builder.() -> Unit) { player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply(change).build() }
  fun TrackSelectionParameters.Builder.choose(type: Int, track: Track) = setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.index)).setTrackTypeDisabled(type, false)
  // Off means off, except for the foreign parts of a film. This is also what TrackMemory understands by it.
  fun TrackSelectionParameters.Builder.noSubtitles() = clearOverridesOfType(C.TRACK_TYPE_TEXT).setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv()).setPreferredTextLanguage(null).setPreferredTextRoleFlags(0)

  @Composable
  fun Pills(modifier: Modifier) {
    Row(modifier.keepsSideways(), Arrangement.spacedBy(8.dp)) {
      val texts = tracks.choices(C.TRACK_TYPE_TEXT)
      val sounds = tracks.choices(C.TRACK_TYPE_AUDIO)
      @Composable
      fun Opener(kind: PlayerMenu, icon: ImageVector, label: String, text: String, onPress: (() -> Unit)? = null) {
        val open = { menu = if (menu == kind) null else kind; last = kind }
        // A press goes on to the next choice, and holding shows all of them.
        PillWithIcon(
          icon, text, "$label: $text", if (onPress == null) open else ({ onPress(); state.stay() }), open,
          Modifier.focusRequester(buttons.getValue(kind)).onGloballyPositioned { places[kind] = it.boundsInRoot() },
        )
      }
      fun nextSubtitles() {
        // As they are now. Compose may still hold this function from before the last press.
        val all = player.currentTracks.choices(C.TRACK_TYPE_TEXT)
        val next = all.getOrNull(if (player.hasNoSubtitles) 0 else all.indexOfFirst { it.isSelected } + 1)
        change { if (next == null) noSubtitles() else choose(C.TRACK_TYPE_TEXT, next) }
        // The button has no room for more than the language, which several may have.
        onSay("Subtitles: ${next?.let { names.getTrackName(it.group.getTrackFormat(it.index)) } ?: "Off"}")
      }
      fun nextSize() {
        state.size.next()
        onSay(if (state.size.isCrop && state.size.full < 1.01f) "Crop, but this one fills the screen already" else "Picture size: ${state.size.name}")
      }
      if (texts.isNotEmpty()) Opener(PlayerMenu.Subtitles, Icons.Subtitles, "Subtitles", texts.firstOrNull { it.isSelected && !player.hasNoSubtitles }?.short ?: "Off", ::nextSubtitles)
      if (sounds.size > 1) Opener(PlayerMenu.Sound, Icons.Sound, "Sound", sounds.firstOrNull { it.isSelected }?.short ?: "")
      Opener(PlayerMenu.Picture, Icons.Picture, "Picture size", state.size.name, ::nextSize)
      state.isDolbyVision?.let { isOn ->
        Opener(PlayerMenu.Format, Icons.Film, "Format", if (isOn) "Dolby Vision" else state.plainHdr) {
          onDolbyVision(!isOn)
          onSay("Format: ${if (isOn) state.plainHdr else "Dolby Vision"}")
        }
      }
      Opener(PlayerMenu.Decoder, Icons.Chip, "Decoder", state.nextDecoding?.short ?: state.decoders.short(state.decoding), onNextDecoding)
    }
  }

  Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.3f), 0.26f to Color.Transparent, 0.44f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.86f)))) {
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = EdgeH, end = EdgeH, bottom = EdgeBottom).onGloballyPositioned { state.controlsTop = it.positionInRoot().y }) {
      val nameLight by animateFloatAsState(if (isSeeking) 0f else 1f, tween(160), label = "name")
      Column(Modifier.graphicsLayer { alpha = nameLight }) {
        if (state.about.isNotEmpty()) Text(state.about, style = Type.Button, color = Ink.copy(alpha = 0.86f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(state.name, Modifier.padding(top = 2.dp), style = Type.fitting(state.name, if (layout.isTv) Type.Page else Type.Title), maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      TimeBar(position, duration, isPlaying, { player.seekTo(it) }, onSkip, state::stay, { isSeeking = it }, Modifier.padding(top = 10.dp))
      Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.SpaceBetween) {
        val style = Type.Meta.copy(fontFeatureSettings = "tnum")
        Text(formatTime(position), style = style)
        if (duration > 0) Text("-${formatTime((duration - position).coerceAtLeast(0))}", style = style)
      }
      Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(BUTTON_SIZE + 4.dp).keepsSideways()) {
        // As many on the left as on the right, so that the main one is exactly in the middle.
        Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(if (layout.width < 600.dp) 8.dp else 12.dp), Alignment.CenterVertically) {
          RoundButton(Icons.Previous, "Previous video", { onStep(-1); state.stay() }, size = BUTTON_SIZE)
          RoundButton(Icons.Back10, "Back 10 seconds", { onSkip(-1, 0) }, size = BUTTON_SIZE, iconSize = 26.dp)
          RoundButton(if (isPlaying) Icons.Pause else Icons.Play, if (isPlaying) "Pause" else "Play", { if (isPlaying) player.pause() else player.play(); state.stay() }, Modifier.focusRequester(play), size = BUTTON_SIZE, isMain = true)
          RoundButton(Icons.Forward10, "Forward 10 seconds", { onSkip(1, 0) }, size = BUTTON_SIZE, iconSize = 26.dp)
          if (hasNext) RoundButton(Icons.Next, "Next video", { onStep(1); state.stay() }, size = BUTTON_SIZE) else Spacer(Modifier.size(BUTTON_SIZE))
        }
      }
    }
    Pills(Modifier.align(Alignment.TopEnd).padding(top = EdgeTop, end = layout.edgeRight))
    fun close() {
      menu = null
      state.stay()
    }
    fun pick(change: TrackSelectionParameters.Builder.() -> Unit) {
      change(change)
      close()
    }
    fun choices(type: Int) = tracks.choices(type).map { track ->
      Choice(names.getTrackName(track.group.getTrackFormat(track.index)), isChosen = track.isSelected) {
        pick { choose(type, track) }
      }
    }
    Menu(
      menu != null, places[menu ?: last] ?: Rect.Zero, title = when (menu ?: last) { PlayerMenu.Subtitles -> "Subtitles"; PlayerMenu.Sound -> "Sound"; PlayerMenu.Picture -> "Picture size"; PlayerMenu.Format -> "Format"; PlayerMenu.Decoder -> "In use now\n${state.decoders.details}" },
      choices = when (menu ?: last) {
        PlayerMenu.Subtitles -> {
          val texts = choices(C.TRACK_TYPE_TEXT)
          listOf(Choice("Off", isChosen = texts.none { it.isChosen }) { pick { noSubtitles() } }) + texts
        }
        PlayerMenu.Sound -> choices(C.TRACK_TYPE_AUDIO)
        PlayerMenu.Format -> listOf(
          Choice("Dolby Vision", "Adjusts the picture scene by scene", state.isDolbyVision == true) { if (state.isDolbyVision == false) onDolbyVision(true); close() },
          Choice(state.plainHdr, "What else is in this film", state.isDolbyVision == false) { if (state.isDolbyVision == true) onDolbyVision(false); close() },
        )
        PlayerMenu.Decoder -> Decoding.entries.map { kind ->
          val note = when (kind) {
            Decoding.Automatic -> "The app picks what works"
            Decoding.HardwarePlus -> "The device's chip, and FFmpeg opens the file. For odd files, not for HDR"
            Decoding.Hardware -> "The device's chip, fast. Best for 4K and HDR"
            Decoding.Software -> "The app itself, slower. For wrong colors or a broken picture"
          }
          Choice(kind.label, note, kind == state.decoding) { onDecoding(kind); close() }
        }
        PlayerMenu.Picture -> {
          val size = state.size
          // The menu stays open for zooming, which takes a few steps to get right.
          listOf(
            Choice("Fit", "The whole picture", size.isFit) { size.fit(); close() },
            Choice("Crop", if (size.full < 1.01f) "This one fills the screen already" else "Fills the screen, cuts off the edges", size.isCrop) { size.crop(); close() },
            Choice("Zoom in", if (size.isCustom) "Now ${size.name}" else "A little at a time", size.isCustom) { if (size.canZoomIn) size.zoomIn() },
            Choice("Zoom out", "") { if (size.canZoomOut) size.zoomOut() },
          )
        }
      },
      onClose = ::close, opener = buttons.getValue(last), width = 280.dp, panel = Panel.OverFilm,
    )
  }
}

private class Track(val group: Tracks.Group, val index: Int) {
  val isSelected = group.isTrackSelected(index)
  /** For a button, where there is little room. */
  val short: String get() = group.getTrackFormat(index).language?.substringBefore('-')?.takeIf { it != C.LANGUAGE_UNDETERMINED }?.uppercase() ?: "On"
}

/** The viewer does not want any. The player may still show those for the foreign parts of a film. */
@get:OptIn(UnstableApi::class)
private val Player.hasNoSubtitles get() = trackSelectionParameters.run { ignoredTextSelectionFlags != 0 && overrides.values.none { it.type == C.TRACK_TYPE_TEXT && it.trackIndices.isNotEmpty() } }

/** Without the ones this device cannot play. */
private fun Tracks.choices(type: Int): List<Track> =
  groups.filter { it.type == type }.flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.map { Track(group, it) } }

@Composable
private fun PillWithIcon(icon: ImageVector, text: String, label: String, onClick: () -> Unit, onHold: () -> Unit, modifier: Modifier) {
  Pressable(onClick, modifier.height(ButtonHeight), label = label, onHold = onHold) {
    Row(Modifier.padding(horizontal = 13.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
      Icon(icon, null, Modifier.size(21.dp))
      Text(text, style = Type.Meta, maxLines = 1)
    }
  }
}

/** Left and right move through the film; a finger can take hold of it anywhere. The time at that point shows above it. If it [isOnlyShown], nobody can select it. */
@Composable
private fun TimeBar(position: Long, duration: Long, isPlaying: Boolean, onSeek: (Long) -> Unit, onSkip: (Int, Int) -> Unit, onStay: () -> Unit, onSeeking: (Boolean) -> Unit, modifier: Modifier, isOnlyShown: Boolean = false) {
  val events = remember { MutableInteractionSource() }
  val isFocused by events.collectIsFocusedAsState()
  /** Where the finger is, from 0 to 1. Below zero without one. */
  var held by remember { mutableFloatStateOf(-1f) }
  val isActive = isFocused || held >= 0f || isOnlyShown
  LaunchedEffect(isActive) { onSeeking(isActive) }
  val fraction = if (held >= 0f) held else if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
  val thickness by animateFloatAsState(if (isActive) 12f else 6f, settling(), label = "thickness")
  val currentSeek by rememberUpdatedState(onSeek)
  val currentStay by rememberUpdatedState(onStay)
  Box(
    modifier.fillMaxWidth().height(28.dp)
      .semantics {
        contentDescription = "Position in the video"
        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        setProgress { onSeek((it * duration).toLong()); true }
      }
      .onKeyEvent { event ->
        val direction = when (event.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
        if (direction != 0 && event.type == KeyEventType.KeyDown) onSkip(direction, event.nativeKeyEvent.repeatCount)
        direction != 0
      }
      .focusable(!isOnlyShown, events)
      .pointerInput(duration) {
        if (duration <= 0) return@pointerInput
        detectTapGestures { currentSeek((it.x / size.width * duration).toLong()) }
      }
      .pointerInput(duration) {
        if (duration <= 0) return@pointerInput
        detectHorizontalDragGestures(
          onDragStart = { held = (it.x / size.width).coerceIn(0f, 1f) },
          onDragEnd = {
            currentSeek((held * duration).toLong())
            held = -1f
          },
          onDragCancel = { held = -1f },
        ) { change, amount ->
          change.consume()
          currentStay()
          held = (held + amount / size.width).coerceIn(0f, 1f)
        }
      }
      .drawBehind {
        val height = thickness.dp.toPx()
        val top = (size.height - height) / 2
        if (Look.isMaterial) {
          // Flat while it stands still. A handle marks the place, which the wave alone would not show exactly.
          drawWave(fraction, Offset.Zero, Size(size.width, size.height), 6.dp, isFlat = !isPlaying)
          drawRoundRect(Lit, Offset((size.width * fraction - 3.dp.toPx()).coerceIn(0f, size.width - 6.dp.toPx()), 0f), Size(6.dp.toPx(), size.height), CornerRadius(3.dp.toPx()))
          if (isFocused) drawRing(RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.height / 2)), 1f)
          return@drawBehind
        }
        val round = CornerRadius(height / 2)
        drawRoundRect(Ink.copy(alpha = 0.34f), Offset(0f, top), Size(size.width, height), round)
        drawRoundRect(Lit, Offset(0f, top), Size((size.width * fraction).coerceAtLeast(height), height), round)
      }
  ) {
    AnimatedVisibility(
      isActive && duration > 0,
      Modifier.layout { measurable, constraints ->
        val bubble = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = 200))
        layout(constraints.maxWidth, constraints.maxHeight) {
          bubble.place((constraints.maxWidth * fraction - bubble.width / 2f).toInt().coerceIn(0, (constraints.maxWidth - bubble.width).coerceAtLeast(0)), -bubble.height - 6.dp.roundToPx())
        }
      },
      enter = scaleIn(settling(), 0.7f) + fadeIn(tween(120)), exit = scaleOut(settling(), 0.7f) + fadeOut(tween(120)),
    ) {
      Text(
        formatTime((fraction * duration).toLong()),
        Modifier.background(Lit, CircleShape).padding(horizontal = 16.dp, vertical = 7.dp),
        style = Type.Row.copy(fontFeatureSettings = "tnum"), color = OnLit,
      )
    }
  }
}

/** Says what plays next, counts down to it, and lets the viewer decide sooner. */
@Composable
private fun NextUp(next: Upcoming, secondsLeft: Int) {
  val first = remember { FocusRequester() }
  FocusFirst(first)
  Box(Modifier.fillMaxSize().padding(start = EdgeH, end = EdgeH, bottom = EdgeBottom + 20.dp)) {
    Column(Modifier.align(Alignment.BottomStart).widthIn(max = 500.dp)) {
      Text("${next.kind} in $secondsLeft", style = Type.Row.copy(fontFeatureSettings = "tnum"))
      Text(next.name, Modifier.padding(top = 4.dp), style = Type.fitting(next.name, if (LocalLayout.current.isLow) Type.Page else Type.Hero), maxLines = 2, overflow = TextOverflow.Ellipsis)
      if (next.about.isNotEmpty()) Text(next.about, Modifier.padding(top = 8.dp), style = Type.Lead, color = Ink.copy(alpha = 0.92f), maxLines = 1, overflow = TextOverflow.Ellipsis)
      Row(Modifier.padding(top = 26.dp), Arrangement.spacedBy(18.dp)) {
        Pressable(next.onPlay, Modifier.height(56.dp).focusRequester(first), isMain = true) {
          Row(Modifier.padding(start = 12.dp, end = 26.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
              Countdown(1f - (secondsLeft - 1f) / next.seconds)
              Icon(Icons.Play, null, Modifier.size(20.dp))
            }
            Text("Play now", style = Type.Row)
          }
        }
        PillButton(next.stop, next.onStop, height = 56.dp)
      }
    }
  }
}

/** A ring that closes as the time runs out. */
@Composable
private fun Countdown(done: Float) {
  val ink = LocalContentColor.current
  val shown by animateFloatAsState(done, tween(1_000, easing = LinearEasing), label = "ring")
  Canvas(Modifier.size(36.dp)) {
    val line = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
    val inset = Offset(2.dp.toPx(), 2.dp.toPx())
    val ring = Size(size.width - 4.dp.toPx(), size.height - 4.dp.toPx())
    drawArc(ink.copy(alpha = 0.22f), 0f, 360f, false, inset, ring, style = line)
    drawArc(ink, -90f, 360f * shown, false, inset, ring, style = line)
  }
}
