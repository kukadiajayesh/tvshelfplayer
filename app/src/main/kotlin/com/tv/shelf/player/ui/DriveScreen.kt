package com.tv.shelf.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.gdrive.DriveStatus
import com.tv.shelf.player.gdrive.GoogleDrive

/** Connects Google Drive, or says how that is going. Its videos appear on Home. */
@Composable
fun DriveScreen(drive: GoogleDrive, onDone: () -> Unit) {
  val state by drive.state.collectAsStateWithLifecycle()
  var signInProblem by remember { mutableStateOf<String?>(null) }
  val signIn = rememberLauncherForActivityResult(StartIntentSenderForResult()) {
    signInProblem = drive.signInProblem(it.data)
    drive.refresh()
  }

  MessageSheet {
    when (val status = state.status) {
      DriveStatus.Loading -> Message(Icons.Cloud, "Looking for videos", "This can take a moment the first time.", isWaiting = true)
      DriveStatus.Ready -> {
        val count = state.drive?.downloads?.videoCount ?: 0
        Message(
          Icons.Check, "Google Drive is connected",
          if (count == 0) "There are no videos in My Drive yet." else "${videoCount(count)} from Google Drive ${if (count == 1) "is" else "are"} on the home screen.", "Done", onDone,
        )
      }
      is DriveStatus.Problem -> Message(Icons.Alert, "Google Drive did not answer", status.message, "Try again", drive::refresh)
      is DriveStatus.SignedOut -> Message(
        if (signInProblem != null) Icons.Alert else Icons.Cloud, "Add Google Drive",
        signInProblem ?: "Its videos appear on the home screen beside the ones from your PCs.", "Sign in with Google",
        { signIn.launch(IntentSenderRequest.Builder(status.prompt.intentSender).build()) },
        facts = listOf(Icons.User to "Uses the Google account on this device", Icons.Check to "Can read your files, never change them"),
      )
    }
  }
}

/** One sheet in the middle, for a [Message]. */
@Composable
internal fun MessageSheet(content: @Composable ColumnScope.() -> Unit) {
  AmbientBackground(shade = 0.5f)
  Box(Modifier.fillMaxSize().padding(start = EdgeH, end = EdgeH, top = EdgeTop, bottom = EdgeBottom), contentAlignment = Alignment.Center) {
    // One sheet that grows and shrinks with what it has to say.
    Column(
      Modifier.widthIn(max = 560.dp).fillMaxWidth().panel(Panel.Menu, RoundedCornerShape(38.dp)).verticalScroll(rememberScrollState()).animateContentSize(settling()).padding(horizontal = 36.dp, vertical = if (LocalLayout.current.isLow) 20.dp else 34.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      content()
    }
  }
  if (LocalLayout.current.isNarrow) BackButton()
}

@Composable
internal fun Message(
  icon: ImageVector, title: String, text: String, action: String? = null, onAction: () -> Unit = {}, isWaiting: Boolean = false, facts: List<Pair<ImageVector, String>> = emptyList(),
  /** A second thing to do, beside the first or, where there is no room, below it. */
  other: String? = null, onOther: () -> Unit = {},
) {
  Icon(icon, null, Modifier.size(if (LocalLayout.current.isLow) 44.dp else 60.dp))
  Text(title, Modifier.padding(top = 14.dp), style = Type.Title, textAlign = TextAlign.Center)
  Text(text, Modifier.padding(top = 8.dp), style = Type.balanced(Type.Lead), color = Ink.copy(alpha = 0.92f), textAlign = TextAlign.Center)
  if (isWaiting) Waiting(Modifier.padding(top = 26.dp))
  if (facts.isNotEmpty()) Column(Modifier.padding(top = 22.dp), Arrangement.spacedBy(12.dp)) {
    facts.forEach { (sign, fact) ->
      Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(sign, null, Modifier.size(24.dp))
        Text(fact, style = Type.Body)
      }
    }
  }
  if (action == null) return
  val isBeside = other != null && !LocalLayout.current.isNarrow
  val width = Modifier.widthIn(min = if (isBeside) 200.dp else 280.dp)
  @Composable
  fun First() {
    // Android gives a button that replaces the focused one its focus too early for the button to
    // notice, and it would not look focused. One frame later there is nothing left to replace.
    key(action) {
      var isReady by remember { mutableStateOf(false) }
      LaunchedEffect(Unit) {
        withFrameNanos {}
        isReady = true
      }
      if (isReady) {
        val button = remember { FocusRequester() }
        FocusFirst(button)
        PillButton(action, onAction, width.focusRequester(button), isMain = true, height = 54.dp)
      }
    }
  }
  if (isBeside) Row(Modifier.padding(top = 28.dp), Arrangement.spacedBy(12.dp)) {
    First()
    PillButton(other, onOther, width, height = 54.dp)
  } else Column(Modifier.padding(top = 28.dp), Arrangement.spacedBy(12.dp)) {
    First()
    if (other != null) PillButton(other, onOther, width, height = 54.dp)
  }
}
