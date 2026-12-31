package com.tv.shelf.player.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text

/** One of several, with a marker that slides to it. A remote control chooses by just going there. */
@Composable
fun Segments(names: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
  val places = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
  var hasFocus by remember { mutableStateOf(false) }
  val current = remember { FocusRequester() }
  Box(modifier.height(44.dp).panel(Panel.Bar, CircleShape).padding(4.dp).clip(CircleShape).horizontalScroll(rememberScrollState())) {
    places[selected]?.let { (left, width) -> Marker(left, width, hasFocus) }
    Row(
      Modifier.fillMaxHeight().onFocusChanged { hasFocus = it.hasFocus }
        // Coming back to the bar must not choose another one, so from outside it always leads to this one.
        .focusProperties { onEnter = { current.requestFocus() } }.focusGroup().selectableGroup()
    ) {
      names.forEachIndexed { index, name ->
        val isSelected = index == selected
        Box(
          Modifier.fillMaxHeight()
            .onPlaced { places[index] = it.positionInParent().x to it.size.width.toFloat() }
            .then(if (isSelected) Modifier.focusRequester(current) else Modifier)
            .onFocusChanged { if (it.isFocused && !isSelected) onSelect(index) }
            .clickable(null, indication = null, role = Role.Tab) { onSelect(index) }
            .semantics { this.selected = isSelected }
            .padding(horizontal = 18.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(name, style = Type.Meta, color = if (isSelected && hasFocus) OnLit else Ink, maxLines = 1)
        }
      }
    }
  }
}

/** Starts out where it belongs, and slides from there to wherever it belongs next. */
@Composable
fun Marker(left: Float, width: Float, isLit: Boolean) {
  val x = animateFloatAsState(left, settling(), label = "left")
  val w = animateFloatAsState(width, settling(), label = "width")
  val light = animateFloatAsState(if (isLit) 1f else 0.2f, tween(120), label = "light")
  Box(Modifier.fillMaxHeight().drawBehind { 
    // Glass is only a little lighter there, Material has a color of its own for it.
    val color = if (Look.isMaterial) lerp(Warm.Chosen, Lit, (light.value - 0.2f) / 0.8f) else Lit
    drawRoundRect(color, Offset(x.value, 0f), Size(w.value, size.height), CornerRadius(size.height / 2), alpha = if (Look.isMaterial) 1f else light.value)
   })
}
