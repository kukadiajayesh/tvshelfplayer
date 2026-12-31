package com.tv.shelf.player.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import com.tv.shelf.player.photos.GooglePhotos
import com.tv.shelf.player.photos.Picking
import kotlinx.coroutines.delay

/** Brings photos over from Google Photos, which the viewer picks there: on a TV with a phone, on a phone right here. */
@Composable
fun GooglePhotosScreen(google: GooglePhotos, onDone: () -> Unit) {
  val state by google.state.collectAsStateWithLifecycle()
  val album by google.album.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val layout = LocalLayout.current
  var signInProblem by remember { mutableStateOf<String?>(null) }
  var isRemoving by remember { mutableStateOf(false) }
  val signIn = rememberLauncherForActivityResult(StartIntentSenderForResult()) {
    signInProblem = google.signInProblem(it.data)
    if (signInProblem == null) google.pick()
  }
  val activity = LocalActivity.current
  // Not when Android only builds the screen again, for example for its dark mode.
  DisposableEffect(google) { onDispose { if (activity?.isChangingConfigurations != true) google.leave() } }
  // The second press has to follow the first one.
  LaunchedEffect(isRemoving) {
    delay(4_000)
    isRemoving = false
  }

  MessageSheet {
    when (val now = state) {
      is Picking.Idle -> {
        val count = album?.photos?.size ?: 0
        if (count == 0) Message(
          if (now.isProblem) Icons.Alert else Icons.Photos, "Photos from Google Photos",
          now.news ?: "Google only shows an app the photos you pick yourself. They are copied to this device.", if (now.isProblem) "Try again" else "Pick photos", google::pick,
          facts = listOf(Icons.User to "Uses the Google account on this device", Icons.Check to "Gets the photos you pick, and no others"),
        ) else Message(
          if (now.isProblem) Icons.Alert else Icons.Check, "${photoCount(count)} from Google Photos",
          now.news ?: "They are copies on this device, in the album Google Photos.", "Done", onDone,
          other = "Pick more", onOther = google::pick,
        )
        if (count > 0) PillButton(if (isRemoving) "Press again to remove them" else "Remove from this device", {
          if (isRemoving) google.removeAll()
          isRemoving = !isRemoving
        }, Modifier.padding(top = 12.dp), height = 54.dp)
      }
      Picking.Starting -> Message(Icons.Photos, "Asking Google Photos", "This only takes a moment.", isWaiting = true)
      is Picking.SignedOut -> Message(
        if (signInProblem != null) Icons.Alert else Icons.Photos, "Connect Google Photos",
        signInProblem ?: "Google asks you to agree first.", "Sign in with Google",
        { signIn.launch(IntentSenderRequest.Builder(now.prompt.intentSender).build()) },
      )
      is Picking.Waiting -> {
        var hasNoBrowser by remember { mutableStateOf(false) }
        // A TV has nothing to pick them with.
        val isElsewhere = layout.isTv || hasNoBrowser
        if (isElsewhere) {
          Message(Icons.Photos, "Pick photos on your phone", "Scan this with a phone that uses the same Google account. When you are done there, the photos appear here.")
          QrCode(now.address, Modifier.padding(top = 22.dp).size(170.dp))
          Text(breakable(now.address), Modifier.padding(top = 14.dp), style = Type.Note, color = Quiet, textAlign = TextAlign.Center)
        } else {
          Message(
            Icons.Photos, "Pick your photos", "Google Photos opens. When you are done there, come back here.", "Open Google Photos",
            {
              try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(now.address)))
              } catch (_: ActivityNotFoundException) {
                hasNoBrowser = true
              }
            },
          )
          Waiting(Modifier.padding(top = 24.dp))
        }
      }
      is Picking.Saving -> Message(Icons.Photos, "Copying your photos", "${if (now.count == 0) "" else "${now.done} of ${now.count}. "}You can go on, they arrive by themselves.", "Done", onDone, isWaiting = true)
    }
  }
}

/** Black on white in both designs, with the white border that cameras look for. */
@Composable
private fun QrCode(text: String, modifier: Modifier) {
  val code = remember(text) { Encoder.encode(text, ErrorCorrectionLevel.M).matrix }
  Canvas(modifier.background(Color.White, RoundedCornerShape(18.dp)).semantics { contentDescription = "QR code with the address below" }) {
    val dot = size.width / (code.width + 8)
    for (y in 0 until code.height) for (x in 0 until code.width) {
      // A little larger, so that no light shows between them.
      if (code.get(x, y).toInt() == 1) drawRect(Color.Black, Offset((x + 4) * dot, (y + 4) * dot), Size(dot + 0.5f, dot + 0.5f))
    }
  }
}
