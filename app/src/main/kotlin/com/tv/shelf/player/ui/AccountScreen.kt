package com.tv.shelf.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tv.shelf.player.account.Account
import com.tv.shelf.player.account.AccountState
import com.tv.shelf.player.account.SyncStatus
import kotlinx.coroutines.launch

/** Asks for the viewer's Google account, or says how things are with it. The app works without one too. */
@Composable
fun AccountScreen(account: Account, onDone: () -> Unit) {
  val state by account.state.collectAsStateWithLifecycle()
  val sync by account.syncStatus.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  val choose = rememberLauncherForActivityResult(StartIntentSenderForResult()) { scope.launch { account.finishSignIn(it.data) } }

  fun signIn(withFiles: Boolean) {
    scope.launch { account.signIn(withFiles)?.let { choose.launch(IntentSenderRequest.Builder(it.intentSender).build()) } }
  }

  MessageSheet {
    when (val now = state) {
      is AccountState.SignedOut ->
        if (now.isBusy) Message(Icons.User, "Signing in", "Choose your account if Google asks for it.", isWaiting = true)
        else Message(
          if (now.problem != null) Icons.Alert else Icons.User, "Sign in to $APP_NAME",
          now.problem?.let { "$it You can also sign in without Drive and Photos." } ?: "Then all your devices have the same list, PCs, settings and progress.",
          "Sign in with Google", { signIn(withFiles = true) },
          facts = listOf(
            Icons.Cloud to "Opens your Google Drive videos and the photos you pick",
            Icons.Check to "Changes no files, and PC passwords stay on this device",
          ),
          // Somebody may not want to share their files, or the Google Cloud project may not be allowed to ask for them.
          other = if (now.problem != null) "Only the account" else "Not now", onOther = { if (now.problem != null) signIn(withFiles = false) else onDone() },
        )
      is AccountState.SignedIn -> {
        val text = when (val status = sync) {
          SyncStatus.Ready -> "Everything is saved in your account."
          SyncStatus.Waiting -> "Not everything is saved in your account yet. That goes on by itself as soon as there is internet."
          is SyncStatus.Problem -> status.message
        }
        Message(
          if (sync is SyncStatus.Problem) Icons.Alert else Icons.Check, now.name.ifBlank { "You are signed in" }, "${now.email}\n$text", "Done", onDone,
          other = "Sign out", onOther = account::signOut, viewer = now.takeIf { sync !is SyncStatus.Problem },
        )
      }
    }
  }
}
