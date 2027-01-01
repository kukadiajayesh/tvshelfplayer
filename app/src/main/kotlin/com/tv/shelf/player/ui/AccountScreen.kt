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

  MessageSheet {
    when (val now = state) {
      is AccountState.SignedOut ->
        if (now.isBusy) Message(Icons.User, "Signing in", "Choose your account if Google asks for it.", isWaiting = true)
        else Message(
          if (now.problem != null) Icons.Alert else Icons.User, "Sign in to $APP_NAME",
          now.problem ?: "Then all your devices have the same.", "Sign in with Google",
          { scope.launch { account.signIn()?.let { choose.launch(IntentSenderRequest.Builder(it.intentSender).build()) } } },
          facts = listOf(
            Icons.Torrent to "Your watch-later list, PCs, settings and progress",
            Icons.Check to "The passwords of your PCs stay on this device",
          ),
          other = "Not now", onOther = onDone,
        )
      is AccountState.SignedIn -> {
        val text = when (val status = sync) {
          SyncStatus.Ready -> "Everything is saved in your account."
          SyncStatus.Waiting -> "Not everything is saved in your account yet. That goes on by itself as soon as there is internet."
          is SyncStatus.Problem -> status.message
        }
        Message(
          if (sync is SyncStatus.Problem) Icons.Alert else Icons.Check, "You are signed in", "${now.email}\n$text", "Done", onDone,
          other = "Sign out", onOther = account::signOut,
        )
      }
    }
  }
}
