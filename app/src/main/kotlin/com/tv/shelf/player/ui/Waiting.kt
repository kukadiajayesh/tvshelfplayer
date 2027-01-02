package com.tv.shelf.player.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Three dots that brighten in turn while something takes a moment. */
@Composable
fun Waiting(modifier: Modifier = Modifier, dot: Dp = 12.dp) {
  // Each change has the whole screen drawn again. Sixty times a second, for as long as it looks for videos, left a TV no time for anything else.
  val lights = if (LocalLayout.current.isTv) steps() else smooth()
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(dot * 0.8f)) {
    lights.forEach { light -> Box(Modifier.size(dot).graphicsLayer { alpha = light.value }.background(Lit, CircleShape)) }
  }
}

@Composable
private fun smooth(): List<State<Float>> {
  val time = rememberInfiniteTransition(label = "waiting")
  return List(3) { time.animateFloat(0.35f, 1f, infiniteRepeatable(tween(750, easing = LinearEasing), RepeatMode.Reverse, StartOffset(it * 200)), label = "dot") }
}

@Composable
private fun steps(): List<State<Float>> {
  val lights = remember { List(3) { mutableFloatStateOf(0.35f) } }
  LaunchedEffect(Unit) {
    var step = 0
    while (true) {
      lights.forEachIndexed { index, light -> light.floatValue = if (index == step) 1f else 0.35f }
      step = (step + 1) % lights.size
      delay(450)
    }
  }
  return lights
}
