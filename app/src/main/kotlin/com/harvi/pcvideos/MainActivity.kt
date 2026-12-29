package com.harvi.pcvideos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import com.harvi.pcvideos.player.PlayerActivity
import com.harvi.pcvideos.ui.ConnectionScreen
import com.harvi.pcvideos.ui.FolderScreen
import com.harvi.pcvideos.ui.HomeScreen
import com.harvi.pcvideos.ui.PcVideosTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent {
      PcVideosTheme {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
          Box(Modifier.fillMaxSize()) { Screens() }
        }
      }
    }
  }

  override fun onStart() {
    super.onStart()
    app.library.refreshIfStale()
  }
}

private const val HOME = "home"
private const val CONNECTION = "connection"

@Composable
private fun Screens() {
  val context = LocalContext.current
  val library = context.app.library
  val state by library.state.collectAsStateWithLifecycle()
  val progress by context.app.progress.all.collectAsStateWithLifecycle()
  // Screens on top of Home, oldest first: CONNECTION or a folder id.
  var stack by rememberSaveable { mutableStateOf(emptyList<String>()) }
  val saved = rememberSaveableStateHolder()

  fun open(screen: String) { stack = stack + screen }
  fun back() {
    stack.lastOrNull()?.let(saved::removeState)
    stack = stack.dropLast(1)
  }
  BackHandler(enabled = stack.isNotEmpty()) { back() }

  val screen = if (state.config.isComplete) stack.lastOrNull() ?: HOME else CONNECTION
  saved.SaveableStateProvider(screen) {
    when (screen) {
      HOME -> HomeScreen(
        state = state,
        progress = progress,
        onFolder = { open(it.id) },
        onVideo = { context.startActivity(PlayerActivity.intent(context, it)) },
        onRefresh = library::refresh,
        onConnection = { open(CONNECTION) },
      )
      CONNECTION -> ConnectionScreen(state.config, library::connect, onDone = { stack = emptyList() })
      else -> {
        val folder = remember(state.drives, screen) { state.folder(screen) }
        if (folder != null) {
          FolderScreen(folder, progress, onFolder = { open(it.id) }, onVideo = { context.startActivity(PlayerActivity.intent(context, it)) })
        } else if (!state.isScanning) {
          // Deleted on the PC since it was opened.
          LaunchedEffect(Unit) { back() }
        }
      }
    }
  }
}
