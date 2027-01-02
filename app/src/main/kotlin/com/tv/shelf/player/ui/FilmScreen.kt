package com.tv.shelf.player.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.isOnGoogleDrive
import com.tv.shelf.player.movies.Films
import com.tv.shelf.player.movies.MovieInfo
import com.tv.shelf.player.player.OtherPlayer

/** The ways to play a video. Without [others] there is only the app's own player. */
class PlayActions(
  val others: List<OtherPlayer>,
  val usual: OtherPlayer?,
  /** In the usual player. */
  val onPlay: (Video, fromStart: Boolean) -> Unit,
  /** In this player; null is the app's own. */
  val onPlayIn: (OtherPlayer?, Video) -> Unit,
  /** Asks for the player on a screen of its own. */
  val onPlayWith: (Video) -> Unit,
)

/** A copy of a film, as text. */
class CopyText(val video: Video, val source: String, val paths: String, val left: String?)

/** What a film is about, and every copy there is of it with where the file is. */
@Composable
fun FilmScreen(film: Video, info: MovieInfo?, all: AllInOne, films: Films, progress: Map<String, Progress>, actions: PlayActions) {
  // The order stays while the page is open, so nothing moves under the viewer's thumb after playing one.
  val videos = remember(film, films) { films.copiesOf(film, progress) }
  val copies = videos.map { copy ->
    CopyText(
      copy, all.source(copy), listOfNotNull(copy, all.copyOf(copy)).joinToString("\n") { it.realPath ?: "Google Drive" },
      all.progress(copy, progress)?.takeIf { it.isResumable }?.status(),
    )
  }
  val picture = rememberBackdrop(film, info?.backdrop)
  val ambience = LocalAmbience.current
  LaunchedEffect(picture) { if (picture != null) ambience.picture = picture }
  if (LocalLayout.current.isNarrow) NarrowFilm(film, info, picture, copies, actions)
  else WideFilm(film, info, copies, actions) {
    if (Look.isMaterial) return@WideFilm CornerPicture(remember(picture) { picture?.asImageBitmap() }, bottom = 0.55f)
    if (picture != null) FullPicture(remember(picture) { picture.asImageBitmap() })
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to shadeOf(0.9f), 0.38f to shadeOf(0.8f), 0.56f to shadeOf(0.46f), 0.8f to Color.Transparent)))
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to shadeOf(0.82f))))
  }
}

/** Goes on for [extra] behind what comes next, which does not move for that. */
private fun Modifier.reachesBelow(extra: Dp) = layout { measurable, constraints ->
  val more = extra.roundToPx()
  val content = measurable.measure(constraints.copy(minHeight = constraints.minHeight + more, maxHeight = constraints.maxHeight + more))
  layout(content.width, content.height - more) { content.place(0, 0) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WideFilm(film: Video, info: MovieInfo?, copies: List<CopyText>, actions: PlayActions, picture: @Composable BoxScope.() -> Unit) {
  val first = remember { FocusRequester() }
  val withButton = remember { FocusRequester() }
  FocusFirst(first)
  val layout = LocalLayout.current
  var isMenuOpen by remember { mutableStateOf(false) }
  /** Which copy the menu is about. */
  var chosen by remember { mutableIntStateOf(0) }
  var button by remember { mutableStateOf(Rect.Zero) }
  val delete = LocalDelete.current
  val name = nameAndYear(film, info).first
  val deletable = copies.filter { it.video.isDeletable }
  val deleteButton = remember { FocusRequester() }
  var isDeleteOpen by remember { mutableStateOf(false) }
  var trash by remember { mutableStateOf(Rect.Zero) }

  Layered(behind = {
    Layered(behind = { picture() }, Modifier.fillMaxSize()) {
      Column(Modifier.fillMaxSize().padding(top = EdgeTop, bottom = EdgeBottom), verticalArrangement = Arrangement.Bottom) {
        // Scrolls where there is little room, such as on a phone on its side.
        Column(Modifier.weight(1f).reachesBelow(20.dp).verticalScroll(rememberScrollState(), reverseScrolling = true).padding(horizontal = EdgeH), verticalArrangement = Arrangement.Bottom) {
          About(film, info, Modifier.widthIn(max = if (Look.isMaterial) besidePicture else 480.dp), isWide = true)
          // What scrolls is cut off at its edge, so the selected button needs room below for its shadow.
          Row(Modifier.padding(top = 22.dp, bottom = 34.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val best = copies.first()
            PillButton(if (best.left != null) "Resume, ${best.left}" else "Play", { actions.onPlay(best.video, false) }, Modifier.focusRequester(first), Icons.Play, isMain = true, height = 48.dp)
            if (best.left != null) PillButton("Start over", { actions.onPlay(best.video, true) }, height = 48.dp)
            if (actions.others.isNotEmpty()) PillButton(
              "Play with…", { isMenuOpen = !isMenuOpen }, height = 48.dp,
              modifier = Modifier.focusRequester(withButton).onGloballyPositioned { button = it.boundsInRoot() },
            )
            // With several copies it first has to be clear which one.
            if (deletable.isNotEmpty()) RoundButton(
              Icons.Trash, "Delete", { if (deletable.size == 1) delete(ToDelete(name, deletable.single().video)) else isDeleteOpen = !isDeleteOpen }, size = 48.dp,
              modifier = Modifier.focusRequester(deleteButton).onGloballyPositioned { trash = it.boundsInRoot() },
            )
          }
        }
        val card = 277.dp
        val density = LocalDensity.current
        val spec = remember(density, layout) { with(density) { RestAt((layout.edgeH + card + 16.dp).toPx()) } }
        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
          LazyRow(
            Modifier.keepsSideways().focusRestorer(), contentPadding = PaddingValues(start = EdgeH, end = EdgeH, top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            items(copies, key = { it.video.id }) { CopyCard(it, Modifier.width(card)) { actions.onPlay(it.video, false) } }
          }
        }
      }
    }
  }, Modifier.fillMaxSize()) {
    val copy = copies[chosen.coerceAtMost(copies.lastIndex)]
    Menu(
      isMenuOpen, button, title = "Play with",
      choices = listOfNotNull(
        // For another copy than the best one.
        Choice("Copy: ${copy.source}, ${copy.video.details}", "Press to choose another") { chosen = (chosen + 1) % copies.size }.takeIf { copies.size > 1 },
      ) + (listOf(null) + actions.others).map { player ->
        Choice(player?.label ?: APP_NAME, player?.note.orEmpty(), isChosen = player == actions.usual) {
          isMenuOpen = false
          actions.onPlayIn(player, copy.video)
        }
      },
      onClose = { isMenuOpen = false }, opener = withButton,
    )
    Menu(
      isDeleteOpen, trash, title = "Delete which copy?",
      choices = deletable.map { doomed ->
        Choice("${doomed.source.removeSuffix(" + Drive")}, ${doomed.video.details}", doomed.video.path.substringAfterLast('\\')) {
          isDeleteOpen = false
          delete(ToDelete(name, doomed.video))
        }
      },
      onClose = { isDeleteOpen = false }, opener = deleteButton, width = 360.dp,
    )
  }
}

/** Title, year, rating and description. */
@Composable
fun About(video: Video, info: MovieInfo?, modifier: Modifier = Modifier, isWide: Boolean) {
  val (name, year) = nameAndYear(video, info)
  About(name, listOfNotNull(year), info, modifier, isWide)
}

@Composable
fun About(name: String, facts: List<String>, info: MovieInfo?, modifier: Modifier = Modifier, isWide: Boolean) {
  Column(modifier) {
    Text(name, style = Type.fitting(name, if (isWide && !LocalLayout.current.isLow) Type.Giant else Type.Hero), maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (Look.isMaterial) Facts(facts, info)
    else Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
      Text(facts.joinToString(" · "), style = Type.Meta, color = Ink.copy(alpha = 0.84f))
      val stars = info?.rating
      if (stars != null) {
        if (facts.isNotEmpty()) Text("·", style = Type.Meta, color = Quiet)
        Icon(Icons.Star, null, Modifier.size(15.dp), tint = Ink.copy(alpha = 0.84f))
        Text("${info.stars?.removePrefix("★ ")} on TMDB", style = Type.Meta, color = Ink.copy(alpha = 0.84f))
      }
    }
    if (!info?.description.isNullOrEmpty()) {
      Text(info.description, Modifier.padding(top = 10.dp), style = Type.Lead, color = Ink.copy(alpha = 0.94f), maxLines = if (isWide) 4 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
    }
  }
}

/** Each on a surface of its own, the rating first. */
@Composable
private fun Facts(facts: List<String>, info: MovieInfo?) {
  FlowRow(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
    val stars = info?.stars
    if (stars != null) Row(Modifier.background(Warm.Fresh, CircleShape).padding(start = 10.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
      Icon(Icons.Star, null, Modifier.size(15.dp), tint = Warm.OnFresh)
      Text("${stars.removePrefix("★ ")} on TMDB", style = Type.Meta, color = Warm.OnFresh)
    }
    facts.forEach { Text(it, Modifier.background(Warm.Raised, CircleShape).padding(horizontal = 14.dp, vertical = 6.dp), style = Type.Meta) }
  }
}

@Composable
private fun CopyCard(copy: CopyText, modifier: Modifier, onClick: () -> Unit) {
  Pressable(onClick, modifier.height(104.dp), RoundedCornerShape(20.dp), Panel.Card, lift = 1.05f) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 13.dp)) {
      Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(if (copy.video.isOnGoogleDrive) Icons.Cloud else Icons.Pc, null, Modifier.size(20.dp))
        Text(copy.source, style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      Text(listOfNotNull(copy.video.details, copy.left).joinToString(" · "), Modifier.padding(top = 2.dp), style = Type.Note, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(breakable(copy.paths), Modifier.weight(1f).padding(top = 4.dp), style = Type.Note.copy(fontSize = Type.Tab.fontSize, lineHeight = Type.Tab.lineHeight), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
  }
}
