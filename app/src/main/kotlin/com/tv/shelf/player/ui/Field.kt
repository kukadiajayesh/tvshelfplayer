package com.tv.shelf.player.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text

/** In Material a field gets a ring when it is selected and keeps its color. */
fun fieldInk(isFocused: Boolean) = if (isFocused && !Look.isMaterial) OnLit else Ink

/** What is behind a field, with [shape]. */
fun Modifier.fieldFrame(isFocused: Boolean, shape: CornerBasedShape, rest: Color) = drawBehind {
  val outline = morphed(shape, 0.dp, 0f)
  val color = if (isFocused && !Look.isMaterial) Lit else rest
  drawPath(Path().apply { addRoundRect(outline) }, color)
  if (Look.isMaterial && isFocused) drawRing(outline, 1f)
}

/** Somewhere to type. [frame] draws what is around it and gets whether it is selected; it has to show the text itself. */
@Composable
fun Field(
  label: String,
  value: String,
  onChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  hint: String = "",
  style: TextStyle = Type.Row,
  keyboardType: KeyboardType = KeyboardType.Text,
  imeAction: ImeAction = ImeAction.Next,
  frame: @Composable (isFocused: Boolean, text: @Composable () -> Unit) -> Unit,
) {
  val focus = LocalFocusManager.current
  val keyboard = LocalSoftwareKeyboardController.current
  val needsFocus = rememberNeedsFocus()
  val events = remember { MutableInteractionSource() }
  val isFocused by events.collectIsFocusedAsState()
  // With the place of the cursor, which decides whether left and right are for the text.
  var typed by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
  if (typed.text != value) typed = TextFieldValue(value, TextRange(value.length))
  val ink = fieldInk(isFocused)
  BasicTextField(
    value = typed,
    onValueChange = {
      typed = it
      if (it.text != value) onChange(it.text)
    },
    // A text field would otherwise keep up, down and OK for itself and trap a remote control.
    modifier = modifier.semantics { contentDescription = label }.onPreviewKeyEvent { event ->
      val action: (() -> Unit)? = when (event.key) {
        Key.DirectionUp -> ({ focus.moveFocus(FocusDirection.Up) })
        Key.DirectionDown -> ({ focus.moveFocus(FocusDirection.Down) })
        Key.DirectionLeft -> ({ focus.moveFocus(FocusDirection.Left); Unit }).takeIf { typed.selection == TextRange.Zero }
        Key.DirectionRight -> ({ focus.moveFocus(FocusDirection.Right); Unit }).takeIf { typed.selection == TextRange(typed.text.length) }
        Key.DirectionCenter -> ({ keyboard?.show() })
        else -> null
      }
      if (action != null && event.type == KeyEventType.KeyDown) action()
      action != null
    },
    textStyle = style.copy(color = ink),
    singleLine = true,
    interactionSource = events,
    cursorBrush = SolidColor(ink),
    visualTransformation = if (keyboardType == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = keyboardType, imeAction = imeAction),
    keyboardActions = KeyboardActions(
      onNext = { focus.moveFocus(FocusDirection.Down) },
      onDone = {
        keyboard?.hide()
        if (needsFocus()) focus.moveFocus(FocusDirection.Down) else focus.clearFocus()
      },
    ),
  ) { text ->
    frame(isFocused) {
      Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty() && hint.isNotEmpty()) Text(hint, style = style, color = ink.copy(alpha = 0.7f), maxLines = 1)
        text()
      }
    }
  }
}
