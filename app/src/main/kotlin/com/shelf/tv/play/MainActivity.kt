package com.shelf.tv.play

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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import com.shelf.tv.play.data.AllInOne
import com.shelf.tv.play.data.Series
import com.shelf.tv.play.data.Video
import com.shelf.tv.play.gdrive.DriveTree
import com.shelf.tv.play.player.PlayerActivity
import com.shelf.tv.play.ui.ConnectionScreen
import com.shelf.tv.play.ui.DriveScreen
import com.shelf.tv.play.ui.FolderScreen
import com.shelf.tv.play.ui.HomeScreen
import com.shelf.tv.play.ui.SeriesScreen
import com.shelf.tv.play.ui.ShelfTvPlayTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent {
      ShelfTvPlayTheme {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
          Box(Modifier.fillMaxSize()) { Screens() }
        }
      }
    }
  }

  override fun onStart() {
    super.onStart()
    app.library.refreshIfStale()
    app.drive.refreshIfStale()
  }
}

private const val HOME = "home"
private const val CONNECTION = "connection"
private const val DRIVE = "drive"

@Composable
private fun Screens() {
  val context = LocalContext.current
  val library = context.app.library
  val state by context.app.everything.collectAsStateWithLifecycle()
  val progress by context.app.progress.all.collectAsStateWithLifecycle()
  val all = remember(state.drives, state.isPcReachable) { AllInOne(state) }
  // Screens on top of Home, oldest first: CONNECTION, DRIVE or a folder id.
  var stack by rememberSaveable { mutableStateOf(emptyList<String>()) }
  val saved = rememberSaveableStateHolder()

  fun open(screen: String) { stack = stack + screen }
  fun back() {
    stack.lastOrNull()?.let(saved::removeState)
    stack = stack.dropLast(1)
  }
  fun play(video: Video) {
    val copy = all.playable(video)
    val other = if (copy.id == video.id) all.copyOf(video) else video
    other?.let { context.app.progress.carryOver(it.id, copy.id) }
    context.startActivity(PlayerActivity.intent(context, copy))
  }
  BackHandler(enabled = stack.isNotEmpty()) { back() }

  val screen = if (state.config.isComplete) stack.lastOrNull() ?: HOME else CONNECTION
  // Android hands the focus of a screen that disappears to the next one before its cards can notice,
  // and the focused card would not look focused. A frame in between leaves nothing to hand over.
  val isReady by key(screen) {
    produceState(false) {
      withFrameNanos {}
      value = true
    }
  }
  if (isReady) saved.SaveableStateProvider(screen) {
    when (screen) {
      HOME -> HomeScreen(
        state = state,
        all = all,
        progress = progress,
        onFolder = { open(it.id) },
        onSeries = { open(it.id) },
        onVideo = ::play,
        onRefresh = {
          library.refresh()
          context.app.drive.refresh()
        },
        onConnection = { open(CONNECTION) },
        onDrive = { open(DRIVE) },
      )
      CONNECTION -> ConnectionScreen(state.config, library::connect, onDone = { stack = emptyList() })
      DRIVE -> DriveScreen(context.app.drive, onDone = ::back)
      else -> if (screen.startsWith(Series.ID_PREFIX)) {
        val series = remember(all, screen) { all.series.firstOrNull { it.id == screen } }
        if (series != null) SeriesScreen(series, all, progress, onVideo = ::play)
        // Nothing left of it since it was opened.
        else if (!state.isScanning && !state.isDriveLoading) LaunchedEffect(Unit) { back() }
      } else {
        val folder = remember(state.drives, screen) { state.folder(screen) }
        if (folder != null) {
          FolderScreen(folder, all, progress, onFolder = { open(it.id) }, onVideo = ::play)
        } else if (!(if (screen.startsWith(DriveTree.SHARE)) state.isDriveLoading else state.isScanning)) {
          // Deleted since it was opened.
          LaunchedEffect(Unit) { back() }
        }
      }
    }
  }
}
