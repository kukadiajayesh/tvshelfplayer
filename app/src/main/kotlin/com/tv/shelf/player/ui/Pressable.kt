package com.tv.shelf.player.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text

/**
 * Anything to choose, with a remote control as well as with a finger. What is selected turns white and rises.
 * Under a finger nothing is ever selected, so there the main thing, [isMain], is always white.
 * [rest] is what it lies on otherwise. Without one, only the content shows.
 */
@Composable
fun Pressable(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  shape: CornerBasedShape = CircleShape,
  rest: Panel? = Panel.Button,
  lift: Float = 1.06f,
  isMain: Boolean = false,
  label: String? = null,
  role: Role = Role.Button,
  /** For OK or a finger held down, which shows more to do with it. */
  onHold: (() -> Unit)? = null,
  content: @Composable BoxScope.() -> Unit,
) {
  val lift = if (LocalStaysInside.current) 1f else lift
  if (Look.isMaterial) return MaterialPressable(onClick, modifier, shape, rest, lift, isMain, label, role, onHold, content)
  val events = remember { MutableInteractionSource() }
  val isFocused by events.collectIsFocusedAsState()
  val isPressed by events.collectIsPressedAsState()
  val isLit = isFocused || isMain && !LocalLayout.current.isTv
  // Only read while drawing. Composing anew for every frame is too much for a slow TV.
  val scale = animateFloatAsState(if (isPressed) 0.97f else if (isFocused) lift else 1f, if (isPressed) tween(90) else settling(), label = "scale")
  val light = animateFloatAsState(if (isLit) 1f else 0f, tween(120), label = "light")
  Box(
    modifier
      .zIndex(if (isFocused) 1f else 0f)
      .graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
        // A shadow would show through glass.
        shadowElevation = if (isFocused) 16.dp.toPx() * light.value else 0f
        this.shape = shape
      }
      .then(if (rest != null) Modifier.panel(rest, shape) else Modifier)
      .drawBehind { if (light.value > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), Lit, alpha = light.value) }
      .pressed(events, role, onHold, onClick)
      .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
    contentAlignment = Alignment.Center,
  ) {
    CompositionLocalProvider(LocalContentColor provides if (isLit) OnLit else Ink) {
      // The label says it all. A screen reader would otherwise read out the text as well.
      if (label == null) content() else Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center, content = content)
    }
  }
}

/**
 * The same in Material. A button that is selected turns amber and less round. Something larger, and the main button,
 * which is amber anyway, get a ring instead, and a different shape too.
 */
@Composable
private fun MaterialPressable(
  onClick: () -> Unit, modifier: Modifier, shape: CornerBasedShape, rest: Panel?, lift: Float, isMain: Boolean, label: String?, role: Role, onHold: (() -> Unit)?,
  content: @Composable BoxScope.() -> Unit,
) {
  val events = remember { MutableInteractionSource() }
  val isFocused by events.collectIsFocusedAsState()
  val isPressed by events.collectIsPressedAsState()
  val isRound = shape === CircleShape
  val hasRing = !isRound || isMain
  val scale = animateFloatAsState(if (isPressed) 0.96f else if (isFocused) 1f + (lift - 1f) * 0.5f else 1f, bouncing(), label = "scale")
  val light = animateFloatAsState(if (isFocused) 1f else 0f, tween(120), label = "light")
  val change = animateFloatAsState(if (isFocused || isPressed) 1f else 0f, bouncing(), label = "shape")
  val base = if (isMain) Lit else rest?.warm ?: Color.Transparent
  Box(
    modifier
      .zIndex(if (isFocused) 1f else 0f)
      .graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
      }
      .drawBehind {
        val outline = morphed(shape, if (isRound) 14.dp else 32.dp, change.value)
        val path = Path().apply { addRoundRect(outline) }
        drawPath(path, base)
        if (hasRing) drawRing(outline, light.value) else if (light.value > 0f) drawPath(path, Lit, alpha = light.value)
      }
      .pressed(events, role, onHold, onClick)
      .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
    contentAlignment = Alignment.Center,
  ) {
    CompositionLocalProvider(LocalContentColor provides if (isMain || isFocused && !hasRing) OnLit else Ink) {
      if (label == null) content() else Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center, content = content)
    }
  }
}

private fun Modifier.pressed(events: MutableInteractionSource, role: Role, onHold: (() -> Unit)?, onClick: () -> Unit) =
  if (onHold == null) clickable(events, indication = null, role = role, onClick = onClick)
  else combinedClickable(events, indication = null, role = role, onLongClickLabel = "More", onLongClick = onHold, onClick = onClick)

/** For rows that fill a panel. Growing when it is selected, a row would reach the edge of the panel, and the same room all around looks better. */
val LocalStaysInside = compositionLocalOf { false }

@Composable
fun StaysInside(content: @Composable () -> Unit) = CompositionLocalProvider(LocalStaysInside provides true, content = content)

/** Big enough for a finger, and a little smaller for a remote, which never misses. */
val ButtonHeight: Dp @Composable get() = if (LocalLayout.current.isTv) 44.dp else 50.dp

@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, isMain: Boolean = false, height: Dp = ButtonHeight) {
  Pressable(onClick, modifier.height(height), isMain = isMain) {
    Row(
      Modifier.padding(start = if (icon != null) height / 3 else height / 2.2f, end = height / 2.2f),
      verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
      if (icon != null) Icon(icon, null, Modifier.size(height / 2.2f))
      Text(text, style = Type.Button, maxLines = 1)
    }
  }
}

@Composable
fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = ButtonHeight, iconSize: Dp = size * 0.46f, isMain: Boolean = false) {
  Pressable(onClick, modifier.defaultMinSize(size, size), isMain = isMain, label = label) { Icon(icon, null, Modifier.size(iconSize)) }
}
