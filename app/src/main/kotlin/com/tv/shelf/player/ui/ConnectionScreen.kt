package com.tv.shelf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tv.shelf.player.data.PcConfig
import kotlinx.coroutines.launch

/** Asks for a PC's address and account, and only saves them once they work. [onRemove] is missing for a new PC. */
@Composable
fun ConnectionScreen(current: PcConfig, connect: suspend (PcConfig) -> String?, onRemove: (suspend () -> Unit)?, onDone: () -> Unit) {
  var name by rememberSaveable { mutableStateOf(current.name) }
  var host by rememberSaveable { mutableStateOf(current.host) }
  var username by rememberSaveable { mutableStateOf(current.username) }
  // Not saved with the others: that would put it, readable, into the system's memory of this app.
  var password by remember { mutableStateOf(current.password) }
  var shares by rememberSaveable { mutableStateOf(current.shares) }
  var isConnecting by remember { mutableStateOf(false) }
  var isSureToRemove by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val first = remember { FocusRequester() }
  FocusFirst(first)

  fun submit() {
    if (isConnecting) return
    if (host.isBlank()) {
      error = "Enter the PC's IP address."
      return
    }
    isConnecting = true
    error = null
    scope.launch {
      error = connect(current.copy(host = host.trim(), username = username.trim(), password = password, shares = shares.trim(), name = name.trim()))
      isConnecting = false
      if (error == null) onDone()
    }
  }

  @Composable
  fun Form(modifier: Modifier) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(if (onRemove == null) "Add a PC" else current.label, Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.headlineMedium)
      Field("IP address of the PC", host, { host = it }, Modifier.focusRequester(first), KeyboardType.Uri)
      Field("Windows username or account email", username, { username = it })
      Field("Password", password, { password = it }, keyboardType = KeyboardType.Password)
      Field("Share names (optional, separated by commas)", shares, { shares = it })
      Field("Your name for this PC (optional)", name, { name = it }, imeAction = ImeAction.Done)
      @Composable
      fun Buttons() {
        Button(onClick = ::submit) { Text(if (isConnecting) "Connecting…" else "Connect") }
        if (onRemove != null) OutlinedButton(onClick = {
          if (!isSureToRemove) isSureToRemove = true
          else if (!isConnecting) scope.launch {
            isConnecting = true
            onRemove()
            onDone()
          }
        }) { Text(if (isSureToRemove) "Press again to remove" else "Remove") }
      }

      @Composable
      fun Problem(modifier: Modifier) {
        error?.let { Text(it, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
      }

      if (LocalLayout.current.isTv) {
        // Beside the buttons: below them it could end up outside the visible part of the picture.
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
          Buttons()
          Problem(Modifier.weight(1f))
        }
      } else {
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Buttons() }
        Problem(Modifier)
      }
    }

  @Composable
  fun Hints(modifier: Modifier) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
      Hint("Find the IP address", "On the PC, open Command Prompt, type ipconfig and read the line “IPv4 Address”.")
      Hint("Share a drive", "Right-click the drive, then Properties, Sharing, Advanced Sharing. Tick “Share this folder”.")
      Hint("What you will see", "Only videos in the Downloads folder of each shared drive, such as D:\\Downloads.")
    }

  val page = Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = EdgeH, vertical = EdgeV)
  if (LocalLayout.current.isNarrow) {
    Column(page, verticalArrangement = Arrangement.spacedBy(32.dp)) {
      Form(Modifier)
      Hints(Modifier)
    }
  } else {
    Row(page, horizontalArrangement = Arrangement.spacedBy(56.dp)) {
      Form(Modifier.weight(1f))
      Hints(Modifier.weight(0.8f).padding(top = 52.dp))
    }
  }
}

@Composable
private fun Hint(title: String, text: String) {
  Column {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
internal fun Field(
  label: String,
  value: String,
  onChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  keyboardType: KeyboardType = KeyboardType.Text,
  imeAction: ImeAction = ImeAction.Next,
) {
  val focus = LocalFocusManager.current
  val keyboard = LocalSoftwareKeyboardController.current
  val needsFocus = rememberNeedsFocus()
  val colors = MaterialTheme.colorScheme
  OutlinedTextField(
    value = value,
    onValueChange = onChange,
    // A text field would otherwise keep up, down and OK for itself and trap a remote control.
    modifier = modifier.fillMaxWidth().onPreviewKeyEvent { event ->
      val action: (() -> Unit)? = when (event.key) {
        Key.DirectionUp -> ({ focus.moveFocus(FocusDirection.Up) })
        Key.DirectionDown -> ({ focus.moveFocus(FocusDirection.Down) })
        Key.DirectionCenter -> ({ keyboard?.show() })
        else -> null
      }
      if (action != null && event.type == KeyEventType.KeyDown) action()
      action != null
    },
    label = { androidx.compose.material3.Text(label) },
    singleLine = true,
    visualTransformation = if (keyboardType == KeyboardType.Password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = keyboardType, imeAction = imeAction),
    keyboardActions = KeyboardActions(
      onNext = { focus.moveFocus(FocusDirection.Down) },
      onDone = {
        keyboard?.hide()
        if (needsFocus()) focus.moveFocus(FocusDirection.Down) else focus.clearFocus()
      },
    ),
    colors = OutlinedTextFieldDefaults.colors(
      focusedTextColor = colors.onSurface,
      unfocusedTextColor = colors.onSurface,
      focusedBorderColor = colors.primary,
      unfocusedBorderColor = colors.onSurfaceVariant,
      focusedLabelColor = colors.primary,
      unfocusedLabelColor = colors.onSurfaceVariant,
      cursorColor = colors.primary,
    ),
  )
}
