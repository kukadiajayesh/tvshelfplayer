package com.tv.shelf.player.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.CardBorder
import androidx.tv.material3.CardColors
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.CardScale
import androidx.tv.material3.CardShape
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButtonDefaults

/*
 * The buttons and cards of TV Material only listen to a remote control. These are the same ones for fingers too.
 * They carry the same names on purpose, so that nobody uses the others by accident.
 */

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
  val presses = remember { MutableInteractionSource() }
  val isTv = LocalLayout.current.isTv
  androidx.tv.material3.Button(
    onClick, modifier.tappable(presses, onClick), interactionSource = presses, content = content,
    contentPadding = if (isTv) ButtonDefaults.ContentPadding else FINGER_SIZED,
    // On a TV the selected button lights up. Under a finger none is ever selected, so the main one always does.
    colors = if (isTv) ButtonDefaults.colors() else ButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
  )
}

@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
  val presses = remember { MutableInteractionSource() }
  androidx.tv.material3.OutlinedButton(
    onClick, modifier.tappable(presses, onClick), interactionSource = presses, content = content,
    contentPadding = if (LocalLayout.current.isTv) OutlinedButtonDefaults.ContentPadding else FINGER_SIZED,
  )
}

@Composable
fun Card(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  shape: CardShape = CardDefaults.shape(),
  colors: CardColors = CardDefaults.colors(),
  scale: CardScale = CardDefaults.scale(),
  border: CardBorder = CardDefaults.border(),
  content: @Composable ColumnScope.() -> Unit,
) {
  val presses = remember { MutableInteractionSource() }
  androidx.tv.material3.Card(
    onClick, modifier.tappable(presses, onClick), shape = shape, colors = colors, scale = scale, border = border, interactionSource = presses, content = content,
  )
}

/** Makes a button with one line of text 48 dp high. */
private val FINGER_SIZED = PaddingValues(horizontal = 18.dp, vertical = 14.dp)

@Composable
private fun Modifier.tappable(presses: MutableInteractionSource, onClick: () -> Unit): Modifier {
  val action by rememberUpdatedState(onClick)
  return pointerInput(presses) {
    detectTapGestures(
      onPress = { position ->
        val press = PressInteraction.Press(position)
        presses.emit(press)
        presses.emit(if (tryAwaitRelease()) PressInteraction.Release(press) else PressInteraction.Cancel(press))
      },
      onTap = { action() },
    )
  }
}
