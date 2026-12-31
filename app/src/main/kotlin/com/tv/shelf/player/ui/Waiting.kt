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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Three dots that brighten in turn while something takes a moment. */
@Composable
fun Waiting(modifier: Modifier = Modifier, dot: Dp = 12.dp) {
  val time = rememberInfiniteTransition(label = "waiting")
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(dot * 0.8f)) {
    repeat(3) { index ->
      val light by time.animateFloat(0.35f, 1f, infiniteRepeatable(tween(750, easing = LinearEasing), RepeatMode.Reverse, StartOffset(index * 200)), label = "dot")
      Box(Modifier.size(dot).graphicsLayer { alpha = light }.background(Color.White, CircleShape))
    }
  }
}
