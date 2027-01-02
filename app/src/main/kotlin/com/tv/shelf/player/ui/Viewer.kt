package com.tv.shelf.player.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.account.AccountState
import com.tv.shelf.player.app

/** The picture of the viewer's Google account, or else the first letter of their name. */
@Composable
fun ViewerPicture(viewer: AccountState.SignedIn, size: Dp, modifier: Modifier = Modifier) {
  val picture by LocalContext.current.app.account.picture.collectAsStateWithLifecycle()
  val shown = picture
  val letter = viewer.label.firstOrNull { it.isLetterOrDigit() }?.uppercase()
  Box(modifier.size(size), contentAlignment = Alignment.Center) {
    if (shown != null) Image(remember(shown) { shown.asImageBitmap() }, null, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
    else if (letter != null) Text(letter, style = Type.Title.copy(fontSize = Type.Title.fontSize * (size / 60.dp)), maxLines = 1)
    else Icon(Icons.User, null, Modifier.size(size * 0.6f))
  }
}

/** Shows on Home who is signed in, and opens the account. Nothing without one. */
@Composable
fun ViewerButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
  val account = LocalContext.current.app.account
  if (!account.isAvailable) return
  val viewer = account.state.collectAsStateWithLifecycle().value as? AccountState.SignedIn ?: return
  Pressable(onClick, modifier.size(44.dp), label = "Your account, ${viewer.label}") { ViewerPicture(viewer, 36.dp) }
}
