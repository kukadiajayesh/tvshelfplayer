package com.tv.shelf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text

class Choice(val name: String, val note: String = "", val isChosen: Boolean = false, val onClick: () -> Unit)

/**
 * A menu that grows out of the button at [from], given in the coordinates of the box around it, and goes back into it.
 * The selection then returns to that button, [opener].
 * It lies above the button, or below one in the upper half. The remote control stays in it until something is chosen or Back is pressed.
 */
@Composable
fun Menu(
  isOpen: Boolean, from: Rect, title: String?, choices: List<Choice>, onClose: () -> Unit, opener: FocusRequester, width: Dp = 300.dp, panel: Panel = Panel.Menu,
  /** Another one of these stands for other choices in the same menu. The selection then begins at the top again. */
  page: Any? = null,
) {
  BackHandler(isOpen, onClose)
  val isOpenNow by rememberUpdatedState(isOpen)
  val needsFocus = rememberNeedsFocus()
  var wasOpen by remember { mutableStateOf(false) }
  // Only now: as long as it is open the menu lets nobody take the selection away.
  LaunchedEffect(isOpen) {
    if (wasOpen && !isOpen && needsFocus()) opener.requestFocus()
    wasOpen = isOpen
  }
  /** The one it opened with. */
  val firstPage = remember(isOpen) { page }
  val edge = 16.dp
  // A finger closes it by going anywhere else.
  if (isOpen) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } })
  // From a button at the top it opens downwards.
  var isBelow by remember { mutableStateOf(false) }
  Box(
    Modifier.layout { measurable, constraints ->
      val gap = 14.dp.roundToPx()
      isBelow = from.center.y < constraints.maxHeight / 2
      val bottom = from.top.toInt() - gap
      val top = from.bottom.toInt() + gap
      val room = if (isBelow) constraints.maxHeight - top else bottom
      val menu = measurable.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = (room - edge.roundToPx()).coerceAtLeast(0)))
      layout(constraints.maxWidth, constraints.maxHeight) {
        val last = constraints.maxWidth - menu.width - edge.roundToPx()
        menu.place((from.left.toInt() - 8.dp.roundToPx()).coerceAtMost(last).coerceAtLeast(edge.roundToPx()), if (isBelow) top else bottom - menu.height)
      }
    }
  ) {
    val origin = if (isBelow) TransformOrigin(0.7f, 0f) else TransformOrigin(0.4f, 1f)
    AnimatedVisibility(isOpen, enter = scaleIn(settling(), 0.8f, origin) + fadeIn(tween(130)), exit = scaleOut(settling(), 0.8f, origin) + fadeOut(tween(150))) {
      val first = remember { FocusRequester() }
      /** Whether OK was pressed in here. It may still be held down from opening the menu, and letting go of it then must not choose anything. */
      val isPressed = remember { booleanArrayOf(false) }
      val start = choices.indexOfFirst { it.isChosen }.coerceAtLeast(0)
      LaunchedEffect(page) {
        // The choices of the page before must be gone, or Android hands the selection on after this.
        if (page != firstPage) withFrameNanos {}
        if (needsFocus()) first.requestFocus()
      }
      Column(
        Modifier.width(width).panel(panel, RoundedCornerShape(24.dp))
          .focusProperties { onExit = { if (isOpenNow) cancelFocusChange() } }
          .onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) isPressed[0] = true
            it.isOk && !isPressed[0]
          }.focusGroup()
          .verticalScroll(rememberScrollState()).padding(8.dp)
      ) {
        if (title != null) Text(title, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = Type.Note, color = Quiet)
        StaysInside { choices.forEachIndexed { index, choice ->
          Pressable(
            choice.onClick, Modifier.fillMaxWidth().heightIn(min = 50.dp).then(if (index == start) Modifier.focusRequester(first) else Modifier),
            RoundedCornerShape(16.dp), rest = null, lift = 1.02f,
          ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text(choice.name, style = Type.Button, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (choice.note.isNotEmpty()) Text(choice.note, style = Type.Note)
              }
              if (choice.isChosen) Icon(Icons.Check, null, Modifier.size(20.dp))
            }
          }
        } }
      }
    }
  }
}
