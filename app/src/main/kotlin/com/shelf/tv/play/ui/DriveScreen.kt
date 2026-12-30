package com.shelf.tv.play.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.shelf.tv.play.gdrive.DriveStatus
import com.shelf.tv.play.gdrive.GoogleDrive

/** Connects Google Drive, or says how that is going. Its videos appear on Home. */
@Composable
fun DriveScreen(drive: GoogleDrive, onDone: () -> Unit) {
  val state by drive.state.collectAsStateWithLifecycle()
  var signInProblem by remember { mutableStateOf<String?>(null) }
  val signIn = rememberLauncherForActivityResult(StartIntentSenderForResult()) {
    signInProblem = drive.signInProblem(it.data)
    drive.refresh()
  }

  when (val status = state.status) {
    DriveStatus.Loading -> Message("Looking for videos on Google Drive…")
    DriveStatus.Ready -> {
      val count = state.drive?.downloads?.videoCount ?: 0
      Message(if (count == 0) "Connected, but there are no videos in My Drive yet." else "Connected. ${videoCount(count)} from Google Drive are on the home screen.", "Done", onDone)
    }
    is DriveStatus.Problem -> Message(status.message, "Try again", drive::refresh)
    is DriveStatus.SignedOut -> Message(
      signInProblem ?: "Use the Google account on this TV to add the videos from its Drive. The app can only read files, never change them.",
      "Sign in with Google",
    ) { signIn.launch(IntentSenderRequest.Builder(status.prompt.intentSender).build()) }
  }
}

@Composable
private fun Message(text: String, action: String? = null, onAction: () -> Unit = {}) {
  Column(Modifier.fillMaxSize().padding(horizontal = EdgeH, vertical = EdgeV), verticalArrangement = Arrangement.Center) {
    Text("Google Drive", style = MaterialTheme.typography.headlineMedium)
    Text(text, Modifier.widthIn(max = 620.dp).padding(top = 8.dp, bottom = 24.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    // Android gives a button that replaces the focused one its focus too early for the button to
    // notice, and it would not look focused. One frame later there is nothing left to replace.
    var isReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
      withFrameNanos {}
      isReady = true
    }
    if (action != null && isReady) {
      val button = remember { FocusRequester() }
      LaunchedEffect(Unit) { button.requestFocus() }
      Button(onClick = onAction, Modifier.focusRequester(button)) { Text(action) }
    }
  }
}
