package com.tv.shelf.player.ui

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import com.tv.shelf.player.photos.GoogleAlbums
import com.tv.shelf.player.photos.GooglePhotos
import com.tv.shelf.player.photos.Linking
import com.tv.shelf.player.photos.Picking
import kotlinx.coroutines.delay

/**
 * Google Photos: whole albums that stay there, or single photos that are copied to this device. The viewer chooses them in
 * Google Photos itself, on a TV with a phone, on a phone right here.
 */
@Composable
fun GooglePhotosScreen(google: GooglePhotos, albums: GoogleAlbums, onDone: () -> Unit) {
  val state by google.state.collectAsStateWithLifecycle()
  val album by google.album.collectAsStateWithLifecycle()
  val linking by albums.state.collectAsStateWithLifecycle()
  val linked by albums.albums.collectAsStateWithLifecycle()
  val isLinked by albums.isLinked.collectAsStateWithLifecycle()
  var signInProblem by remember { mutableStateOf<String?>(null) }
  var isRemoving by remember { mutableStateOf(false) }
  val signIn = rememberLauncherForActivityResult(StartIntentSenderForResult()) {
    signInProblem = google.signInProblem(it.data)
    if (signInProblem == null) { if (linking is Linking.SignedOut) albums.choose() else google.pick() }
  }
  val activity = LocalActivity.current
  // Not when Android only builds the screen again, for example for its dark mode.
  DisposableEffect(google) { onDispose {
    if (activity?.isChangingConfigurations == true) return@onDispose
    google.leave()
    albums.leave()
  } }
  // The second press has to follow the first one.
  LaunchedEffect(isRemoving) {
    delay(4_000)
    isRemoving = false
  }

  @Composable
  fun SignIn(prompt: PendingIntent) = Message(
    if (signInProblem != null) Icons.Alert else Icons.Photos, "Connect Google Photos",
    signInProblem ?: "Google asks you to agree first.", "Sign in with Google",
    { signIn.launch(IntentSenderRequest.Builder(prompt.intentSender).build()) },
  )

  MessageSheet {
    when (val now = linking) {
      is Linking.Idle -> when (val picking = state) {
        is Picking.Idle -> {
          val count = album?.photos?.size ?: 0
          val isProblem = now.isProblem || picking.isProblem
          val news = now.news ?: picking.news
          val names = linked.joinToString(limit = 4) { it.name }
          if (linked.isEmpty() && count == 0) Message(
            if (isProblem) Icons.Alert else Icons.Photos, "Photos from Google Photos",
            news ?: "Choose whole albums, or pick single photos. Google shows an app nothing else.", "Choose albums", albums::choose,
            facts = listOf(Icons.Cloud to "Albums stay in Google Photos and need the internet", Icons.Check to "Single photos are copied to this device"),
            other = "Pick photos", onOther = google::pick,
          ) else Message(
            if (isProblem) Icons.Alert else Icons.Check,
            if (linked.isEmpty()) "${photoCount(count)} from Google Photos" else if (linked.size == 1) "1 album from Google Photos" else "${linked.size} albums from Google Photos",
            news ?: listOfNotNull("$names, with ${photoCount(linked.sumOf { it.photos.size })}.".takeIf { linked.isNotEmpty() }, "${photoCount(count)} copied to this device.".takeIf { count > 0 }).joinToString(" "),
            "Done", onDone, other = if (linked.isEmpty()) "Choose albums" else "Change albums", onOther = albums::choose,
          )
          if (isLinked || count > 0) FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(12.dp)) {
            if (linked.isNotEmpty() || count > 0) PillButton(if (count > 0) "Pick more photos" else "Pick photos", google::pick)
            PillButton(if (isRemoving) "Press again to remove" else "Remove from this app", {
              if (isRemoving) {
                if (count > 0) google.removeAll()
                if (isLinked) albums.disconnect()
              }
              isRemoving = !isRemoving
            })
          }
        }
        Picking.Starting -> Message(Icons.Photos, "Asking Google Photos", "This only takes a moment.", isWaiting = true)
        is Picking.SignedOut -> SignIn(picking.prompt)
        is Picking.Waiting -> Elsewhere(picking.address, "Pick photos on your phone", "the photos appear here", "Pick your photos")
        is Picking.Saving -> Message(Icons.Photos, "Copying your photos", "${if (picking.count == 0) "" else "${picking.done} of ${picking.count}. "}You can go on, they arrive by themselves.", "Done", onDone, isWaiting = true)
      }
      Linking.Starting -> Message(Icons.Photos, "Asking Google Photos", "This only takes a moment.", isWaiting = true)
      is Linking.SignedOut -> SignIn(now.prompt)
      is Linking.Waiting -> {
        Elsewhere(now.address, "Choose albums on your phone", "your albums appear here", "Choose your albums")
        // Google does not tell when somebody has looked and left everything as it was.
        if (now.hasSome) PillButton("I'm done", albums::finish, Modifier.padding(top = 16.dp))
      }
      Linking.Listing -> Message(Icons.Photos, "Looking into your albums", "You can go on, they appear by themselves.", "Done", onDone, isWaiting = true)
    }
  }
}

/** Sends the viewer to [address] in Google Photos: with a phone if there is nothing here to open it with. */
@Composable
private fun Elsewhere(address: String, title: String, result: String, titleHere: String) {
  val context = LocalContext.current
  var hasNoBrowser by remember { mutableStateOf(false) }
  if (LocalLayout.current.isTv || hasNoBrowser) {
    Message(Icons.Photos, title, "Scan this with a phone that uses the same Google account. When you are done there, $result.")
    QrCode(address, Modifier.padding(top = 22.dp).size(170.dp))
    Text(breakable(address), Modifier.padding(top = 14.dp), style = Type.Note, color = Quiet, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
  } else {
    Message(
      Icons.Photos, titleHere, "Google Photos opens. When you are done there, come back here.", "Open Google Photos",
      {
        try {
          context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
        } catch (_: ActivityNotFoundException) {
          hasNoBrowser = true
        }
      },
    )
    Waiting(Modifier.padding(top = 24.dp))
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
