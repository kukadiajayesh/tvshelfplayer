package com.tv.shelf.player.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.isOnGoogleDrive
import com.tv.shelf.player.movies.MovieInfo
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** How much of the sheet with the copies always shows. */
private val SHEET_HEAD = 92.dp

/** How far the sheet is up: from 0, only its head shows, to 1, all of it. */
private val AnchoredDraggableState<Boolean>.raised: Float
  get() {
    val low = anchors.positionOf(false)
    val high = anchors.positionOf(true)
    return if (low.isNaN() || high.isNaN() || low == high || offset.isNaN()) 0f else ((low - offset) / (low - high)).coerceIn(0f, 1f)
  }

/** The page of a film on a phone held upright. The copies are in a sheet to pull up from below. */
@Composable
fun NarrowFilm(film: Video, info: MovieInfo?, picture: Bitmap?, copies: List<CopyText>, actions: PlayActions) {
  val layout = LocalLayout.current
  var chosen by rememberSaveable { mutableIntStateOf(0) }
  val copy = copies[chosen.coerceAtMost(copies.lastIndex)]
  val sheet = remember { AnchoredDraggableState(false) }
  val head = SHEET_HEAD + layout.safeBottom

  Layered(behind = {
    Box(Modifier.fillMaxSize().background(Color.Black))
    // Steps back exactly as far as the sheet has come up.
    Box(
      Modifier.fillMaxSize().graphicsLayer {
        val p = sheet.raised
        scaleX = 1f - 0.07f * p
        scaleY = 1f - 0.07f * p
        translationY = 14.dp.toPx() * p
        transformOrigin = TransformOrigin(0.5f, 0f)
        shape = RoundedCornerShape(34.dp * p)
        clip = p > 0f
      }.background(Night)
    ) {
      Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().height((layout.height * 0.52f).coerceIn(280.dp, 520.dp))) {
          if (picture != null) FullPicture(remember(picture) { picture.asImageBitmap() })
          Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Night.copy(alpha = 0.2f), 0.3f to Color.Transparent, 0.5f to Color.Transparent, 0.86f to Night.copy(alpha = 0.78f), 1f to Night)))
        }
        // Reaches up into the picture.
        Column(Modifier.offset(y = (-72).dp).padding(horizontal = EdgeH).padding(bottom = head)) {
          About(film, info, isWide = false)
          Row(Modifier.padding(top = 22.dp), Arrangement.spacedBy(12.dp)) {
            PillButton(if (copy.left != null) "Resume, ${copy.left}" else "Play", { actions.onPlay(copy.video, false) }, Modifier.weight(1f), Icons.Play, isMain = true, height = 56.dp)
            if (actions.others.isNotEmpty()) RoundButton(Icons.OtherApp, "Play with another player", { actions.onPlayWith(copy.video) }, size = 56.dp)
          }
          if (copy.left != null) PillButton("Start over", { actions.onPlay(copy.video, true) }, Modifier.padding(top = 12.dp).fillMaxWidth(), height = 50.dp)
        }
      }
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.42f * sheet.raised }.background(Color.Black))
  }, Modifier.fillMaxSize()) {
    BackButton(Modifier.align(Alignment.TopStart))
    CopiesSheet(sheet, nameAndYear(film, info).first, copies, copy, { chosen = it })
  }
}

@Composable
fun BackButton(modifier: Modifier = Modifier) {
  val back = LocalBack.current
  RoundButton(Icons.Back, "Back", back, modifier.padding(start = EdgeH, top = EdgeTop), size = 48.dp, iconSize = 24.dp)
}

@Composable
private fun BoxScope.CopiesSheet(sheet: AnchoredDraggableState<Boolean>, name: String, copies: List<CopyText>, chosen: CopyText, onChoose: (Int) -> Unit) {
  val layout = LocalLayout.current
  val density = LocalDensity.current
  val delete = LocalDelete.current
  val scope = rememberCoroutineScope()
  var height by remember { mutableIntStateOf(0) }
  val head = with(density) { (SHEET_HEAD + layout.safeBottom).toPx() }
  SideEffect {
    if (height > 0) sheet.updateAnchors(DraggableAnchors {
      false at (height - head).coerceAtLeast(0f)
      true at 0f
    }, if (sheet.offset.isNaN()) sheet.currentValue else sheet.targetValue)
  }
  Column(
    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
      .onSizeChanged { height = it.height }
      .offset { IntOffset(0, if (sheet.offset.isNaN()) (height - head).roundToInt().coerceAtLeast(0) else sheet.offset.roundToInt()) }
      .panel(Panel.Menu, RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp))
      // Goes where the finger was throwing it, with the speed it had.
      .anchoredDraggable(sheet, Orientation.Vertical, flingBehavior = AnchoredDraggableDefaults.flingBehavior(sheet, animationSpec = thrown()))
  ) {
    val isOpen = sheet.targetValue
    Column(
      Modifier.fillMaxWidth().height(SHEET_HEAD)
        .clickable(null, indication = null, role = Role.Button) { scope.launch { sheet.animateTo(!isOpen, settling()) } }
        .semantics { stateDescription = if (isOpen) "Open" else "Closed" }
        .padding(horizontal = 24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Box(Modifier.padding(top = 10.dp, bottom = 11.dp).size(38.dp, 5.dp).background(Ink.copy(alpha = 0.5f), CircleShape))
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(if (copies.size == 1) "1 copy" else "${copies.size} copies", style = Type.Section)
          Text("${if (copies.size == 1) "On" else "Playing from"} ${chosen.source}, ${chosen.video.details}", style = Type.Meta, color = Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val turn by animateFloatAsState(if (isOpen) 0f else 180f, settling(), label = "arrow")
        Icon(Icons.Down, null, Modifier.size(24.dp).graphicsLayer { rotationZ = turn })
      }
    }
    // Nothing of the first copy peeks out while the sheet is down.
    Column(Modifier.graphicsLayer { alpha = (sheet.raised * 5).coerceAtMost(1f) }.heightIn(max = layout.height * 0.55f).verticalScroll(rememberScrollState()).selectableGroup().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp + layout.safeBottom)) {
      copies.forEachIndexed { index, copy ->
        val isChosen = copy === chosen
        Row(
          Modifier.fillMaxWidth().background(if (!isChosen) Color.Transparent else if (Look.isMaterial) Warm.Chosen else Ink.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
            .selectable(isChosen, null, null, role = Role.RadioButton) { onChoose(index) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
          Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
          Icon(if (copy.video.isOnGoogleDrive) Icons.Cloud else Icons.Pc, null, Modifier.size(28.dp))
          Column(Modifier.weight(1f)) {
            Text(copy.source, style = Type.Row)
            Text(listOfNotNull(copy.video.details, copy.left).joinToString(" · "), style = Type.Note, color = Quiet)
            Text(breakable(copy.paths), Modifier.padding(top = 3.dp), style = Type.Note, color = Quiet)
          }
          if (isChosen) Icon(Icons.Check, null, Modifier.size(24.dp))
          if (copy.video.isDeletable) RoundButton(Icons.Trash, "Delete the copy on ${copy.source.removeSuffix(" + Drive")}, ${copy.video.details}", { delete(ToDelete(name, copy.video)) }, size = 44.dp)
        }
      }
    }
  }
}
