package com.tv.shelf.player

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.LibraryRepository
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.files.Entry
import com.tv.shelf.player.files.isSound
import com.tv.shelf.player.movies.Films
import com.tv.shelf.player.movies.MovieInfo
import com.tv.shelf.player.movies.infoKey
import com.tv.shelf.player.player.OtherPlayer
import com.tv.shelf.player.player.PlayerActivity
import com.tv.shelf.player.torrent.TorrentSource
import com.tv.shelf.player.torrent.readUpTo
import com.tv.shelf.player.ui.APP_NAME
import com.tv.shelf.player.ui.AccountScreen
import com.tv.shelf.player.ui.AlbumScreen
import com.tv.shelf.player.ui.Ambience
import com.tv.shelf.player.ui.AmbientBackground
import com.tv.shelf.player.ui.ConnectionScreen
import com.tv.shelf.player.ui.DeleteDialog
import com.tv.shelf.player.ui.DriveFolderScreen
import com.tv.shelf.player.ui.DriveScreen
import com.tv.shelf.player.ui.FileActions
import com.tv.shelf.player.ui.FilesScreen
import com.tv.shelf.player.ui.FilmScreen
import com.tv.shelf.player.ui.FolderFilesScreen
import com.tv.shelf.player.ui.FolderScreen
import com.tv.shelf.player.ui.GalleryScreen
import com.tv.shelf.player.ui.GooglePhotosScreen
import com.tv.shelf.player.ui.HomeActions
import com.tv.shelf.player.ui.HomeScreen
import com.tv.shelf.player.ui.LocalAmbience
import com.tv.shelf.player.ui.LocalBack
import com.tv.shelf.player.ui.LocalDelete
import com.tv.shelf.player.ui.LocalLayout
import com.tv.shelf.player.ui.LocalMovies
import com.tv.shelf.player.ui.PlayActions
import com.tv.shelf.player.ui.PlayWithDialog
import com.tv.shelf.player.ui.PlayersScreen
import com.tv.shelf.player.ui.SearchScreen
import com.tv.shelf.player.ui.SeriesScreen
import com.tv.shelf.player.ui.SettingsScreen
import com.tv.shelf.player.ui.ToDelete
import com.tv.shelf.player.ui.TorrentScreen
import com.tv.shelf.player.ui.TvShelfPlayerTheme
import com.tv.shelf.player.ui.VideoFoldersScreen
import com.tv.shelf.player.ui.currentLayout
import com.tv.shelf.player.ui.details
import com.tv.shelf.player.ui.isTv
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    app.library.viewerIsBusy()
    return super.dispatchKeyEvent(event)
  }

  override fun dispatchTouchEvent(event: MotionEvent): Boolean {
    app.library.viewerIsBusy()
    return super.dispatchTouchEvent(event)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Opened from another place than the last time, Android puts a second one on top of the player that is still open.
    if (!isTaskRoot && intent.action == Intent.ACTION_MAIN) return finish()
    // Only once, and not again after the device was turned.
    if (savedInstanceState == null) offerTorrent(intent)
    val isTv = isTv
    if (!isTv) enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
    setContent {
      TvShelfPlayerTheme {
        CompositionLocalProvider(LocalLayout provides currentLayout(isTv), LocalAmbience provides remember { Ambience() }) {
          Box(Modifier.fillMaxSize()) { Screens() }
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    offerTorrent(intent)
  }

  /** Another app may hand over a link or a file. It is only shown, and nothing happens before the viewer agrees. */
  private fun offerTorrent(intent: Intent) {
    val address = intent.data?.takeIf { intent.action == Intent.ACTION_VIEW } ?: return
    if (address.scheme != "content") {
      TorrentSource.ofLink(address.toString())?.let { app.torrents.offered.value = it }
      return
    }
    lifecycleScope.launch(Dispatchers.IO) {
      val source = try {
        val name = contentResolver.query(address, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        val bytes = contentResolver.openInputStream(address)?.use { it.readUpTo(TorrentSource.MAX_FILE + 1) }
        if (bytes == null || bytes.size > TorrentSource.MAX_FILE) null else TorrentSource.ofFile(name ?: "Torrent", bytes)
      } catch (e: IOException) {
        null
      } catch (e: RuntimeException) {
        // It comes from the other app, which may do anything.
        null
      }
      if (source != null) app.torrents.offered.value = source
      else withContext(Dispatchers.Main) { Toast.makeText(this@MainActivity, "The torrent file could not be read.", Toast.LENGTH_LONG).show() }
    }
  }

  override fun onStart() {
    super.onStart()
    app.isInFront = true
    app.library.refreshIfStale()
  }

  override fun onStop() {
    super.onStop()
    app.isInFront = false
  }
}

private const val HOME = "home"
private const val SEARCH = "search"
private const val SETTINGS = "settings"
private const val NEW_PC = "new-pc"
/** Followed by the id of a PC. */
private const val PC = "pc-settings:"
/** Followed by the id of a PC. */
private const val VIDEO_FOLDERS = "video-folders:"
private const val DRIVE = "drive"
/** Followed by the id of a folder in Google Drive, a line and its name. */
private const val DRIVE_FOLDER = "drive-folder:"
private const val PLAYER = "player"
private const val ACCOUNT = "account"
private const val TORRENT = "torrent"
private const val GALLERY = "gallery"
private const val GOOGLE_PHOTOS = "google-photos"
private const val FILES = "files"
/** Followed by the id of a folder on a PC. */
private const val BROWSE = "browse:"
/** Followed by the id of an album. */
private const val ALBUM = "album:"
/** Followed by a video id. No folder id starts like this: a share name cannot contain a colon. */
private const val FILM = "film:"

/** The library, sorted for the screens. */
private class Collection(private val state: LibraryState, private val movies: Map<String, MovieInfo>) {
  val drives = state.drives
  fun isOf(state: LibraryState, movies: Map<String, MovieInfo>) =
    state.drives === this.state.drives && state.unreachable == this.state.unreachable && state.pcs == this.state.pcs && movies === this.movies
  val all = AllInOne(state)
  val films = Films(all, movies).prepare()
}

/** Still there when Android makes the activity anew, such as after turning a phone. */
private var lastCollection: Collection? = null

/**
 * Sorted anew in the background when something has changed, and not for every single folder while there is more to come.
 * Null until that was done once, which takes a TV a moment with thousands of videos.
 */
@Composable
private fun rememberCollection(library: LibraryRepository, movies: Map<String, MovieInfo>): Collection? {
  val latest by rememberUpdatedState(movies)
  return produceState(lastCollection?.takeIf { it.isOf(library.state.value, movies) }) {
    combine(library.state, snapshotFlow { latest }, ::Pair).conflate().collect { (state, movies) ->
      if (value?.isOf(state, movies) == true) return@collect
      value = withContext(Dispatchers.Default) { Collection(state, movies) }.also { lastCollection = it }
      delay(300)
    }
  }.value
}

@Composable
private fun Screens() {
  val context = LocalContext.current
  val library = context.app.library
  val movies by context.app.movies.all.collectAsStateWithLifecycle()
  val collection = rememberCollection(library, movies) ?: return AmbientBackground()
  // While it is looking for videos, every folder with some changes the drives. Nothing else has to be drawn again for that.
  val rest by remember { library.state.map { it.copy(drives = emptyList()) }.distinctUntilChanged() }.collectAsStateWithLifecycle(library.state.value.copy(drives = emptyList()))
  val state = remember(rest, collection) { rest.copy(drives = collection.drives) }
  val progress by context.app.progress.all.collectAsStateWithLifecycle()
  val all = collection.all
  // Screens on top of Home, oldest first: one of the constants above or a folder id.
  var stack by rememberSaveable { mutableStateOf(if (context.app.account.shouldAsk) listOf(ACCOUNT) else emptyList()) }
  val saved = rememberSaveableStateHolder()

  fun open(screen: String) { stack = stack + screen }
  fun back() {
    // Going back is an answer too.
    if (stack.lastOrNull() == ACCOUNT) context.app.account.answered()
    stack.lastOrNull()?.let(saved::removeState)
    stack = stack.dropLast(1)
  }
  val otherPlayers = context.app.otherPlayers
  var players by remember { mutableStateOf(emptyList<OtherPlayer>()) }
  val preferred by otherPlayers.preference.collectAsStateWithLifecycle(otherPlayers.preferred)
  val usualPlayer = players.firstOrNull { it.packageName == preferred }
  // Some may have been installed or removed in the meantime. Asking all of them for their names takes a TV a third of a second.
  val scope = rememberCoroutineScope()
  LifecycleResumeEffect(Unit) {
    val asking = scope.launch { players = withContext(Dispatchers.IO) { otherPlayers.installed() } }
    onPauseOrDispose { asking.cancel() }
  }
  val launcher = rememberLauncherForActivityResult(StartActivityForResult()) { otherPlayers.closed(it, context.app.progress) }
  fun playWith(player: OtherPlayer?, video: Video, fromStart: Boolean = false) {
    val copy = all.playable(video)
    val other = if (copy.id == video.id) all.copyOf(video) else video
    other?.let { context.app.progress.carryOver(it.id, copy.id) }
    if (player != null) try {
      val title = movies[copy.infoKey]?.displayTitle ?: copy.title.name
      val resumeAt = context.app.progress[copy.id]?.takeIf { it.isResumable && !fromStart }?.positionMs
      return launcher.launch(otherPlayers.open(player, copy, title, resumeAt))
    } catch (_: ActivityNotFoundException) {
      // Removed just now, or not as open to others as it says.
    } catch (_: SecurityException) {
    }
    otherPlayers.stop()
    context.startActivity(PlayerActivity.intent(context, copy, fromStart))
  }
  fun play(video: Video) = playWith(usualPlayer, video)
  /** From a folder. Nothing but the built-in player goes on to the next song. */
  fun playFile(video: Video) = playWith(usualPlayer.takeIf { !video.isSound }, video)
  var toPlayWith by remember { mutableStateOf<Video?>(null) }
  val playing = PlayActions(
    players, usualPlayer,
    onPlay = { video, fromStart -> playWith(usualPlayer, video, fromStart) },
    onPlayWith = { toPlayWith = it },
  )
  val films = collection.films
  fun openFilm(video: Video) = if (all.isFilm(video)) open(FILM + video.id) else play(video)
  BackHandler(enabled = stack.isNotEmpty()) { back() }
  val offered by context.app.torrents.offered.collectAsStateWithLifecycle()
  LaunchedEffect(offered) { if (offered != null && TORRENT !in stack) open(TORRENT) }

  var toDelete by remember { mutableStateOf<ToDelete?>(null) }
  toDelete?.let { DeleteDialog(it) { toDelete = null } }
  toPlayWith?.let { video ->
    // Nothing moves while the viewer is choosing. Of a file from anywhere else than the library there is only that one.
    val copies = remember(video) { films.copiesOf(video, progress).takeIf { all -> all.any { it.id == video.id } } ?: listOf(video) }
    var chosen by remember(video) { mutableIntStateOf(copies.indexOfFirst { it.id == video.id }) }
    val order = remember(video) { otherPlayers.byPicks(players, usualPlayer) }
    PlayWithDialog(
      movies[video.infoKey]?.displayTitle ?: video.title.name, usualPlayer, order, otherPlayers.pickedOften(order),
      copies.map { "${all.source(it)}, ${it.details}" }, chosen, onCopy = { chosen = it }, onClose = { toPlayWith = null },
    ) {
      otherPlayers.picked(it)
      toPlayWith = null
      playWith(it, copies[chosen])
    }
  }

  val screen = stack.lastOrNull() ?: HOME
  // Android hands the focus of a screen that disappears to the next one before its cards can notice,
  // and the focused card would not look focused. A frame in between leaves nothing to hand over.
  val isReady by key(screen) {
    produceState(false) {
      withFrameNanos {}
      value = true
    }
  }
  if (isReady) CompositionLocalProvider(LocalMovies provides movies, LocalBack provides ::back, LocalDelete provides { toDelete = it }) { saved.SaveableStateProvider(screen) {
    when (screen) {
      HOME -> HomeScreen(
        state, all, films, progress,
        HomeActions(
          onFolder = { open(it.id) },
          onSeries = { open(it.id) },
          onVideo = ::play,
          onFilm = ::openFilm,
          onSearch = { open(SEARCH) },
          onRefresh = library::refresh,
          onSettings = { open(SETTINGS) },
          onAccount = { open(ACCOUNT) },
          onAddPc = { open(NEW_PC) },
          onDrive = { open(DRIVE) },
          onTorrent = { open(TORRENT) },
          onPhotos = { open(GALLERY) },
          onFiles = { open(FILES) },
        ),
      )
      SEARCH -> SearchScreen(state, all, films, progress, onSeries = { open(it.id) }, onFolder = { open(it.id) }, onVideo = ::openFilm)
      SETTINGS -> {
        val drive by context.app.drive.status.collectAsStateWithLifecycle()
        SettingsScreen(state, drive, onPc = { open(PC + it.id) }, onAdd = { open(NEW_PC) }, onDrive = { open(DRIVE) }, player = usualPlayer?.label ?: APP_NAME, onPlayer = { open(PLAYER) }, onAccount = { open(ACCOUNT) })
      }
      NEW_PC -> ConnectionScreen(PcConfig(), { library.connect(it, isNew = true) }, onRemove = null, onFolders = null) {
        back()
        open(VIDEO_FOLDERS + library.state.value.pcs.last().id)
      }
      GALLERY -> GalleryScreen(onAlbum = { open(ALBUM + it.id) }, onGoogle = { open(GOOGLE_PHOTOS) })
      GOOGLE_PHOTOS -> GooglePhotosScreen(context.app.gallery.google, context.app.gallery.albums, onDone = ::back)
      TORRENT -> TorrentScreen(progress) { context.startActivity(PlayerActivity.intent(context, it)) }
      ACCOUNT -> AccountScreen(context.app.account, onDone = ::back)
      DRIVE -> DriveScreen(context.app.drive, onFolder = { open("$DRIVE_FOLDER${it.id}|${it.name}") }, onPlay = ::playFile)
      FILES -> FilesScreen(onDrive = { open(BROWSE + it.id) }, onGoogleDrive = { open(DRIVE) }, onAddPc = { open(NEW_PC) })
      PLAYER -> PlayersScreen("Video player", "Movies, episodes and clips open in the one you choose.", players, usualPlayer) {
        otherPlayers.preferred = it?.packageName
        back()
      }
      else -> if (screen.startsWith(Series.ID_PREFIX)) {
        val series = remember(all, screen) { all.series.firstOrNull { it.id == screen } }
        if (series != null) SeriesScreen(series, all, progress, onVideo = ::play, onPlayWith = if (players.isEmpty()) null else playing.onPlayWith)
        // Nothing left of it since it was opened.
        else if (!state.isScanning) LaunchedEffect(Unit) { back() }
      } else if (screen.startsWith(ALBUM)) {
        val gallery by context.app.gallery.state.collectAsStateWithLifecycle()
        val album = remember(gallery.albums, screen) { gallery.albums.firstOrNull { ALBUM + it.id == screen } }
        if (album != null) AlbumScreen(album)
        // Also after Android has restarted the app: albums are not kept.
        else if (!gallery.isLooking) LaunchedEffect(Unit) { back() }
      } else if (screen.startsWith(BROWSE)) {
        FolderFilesScreen(
          remember(screen) { Entry.folderOf(screen.removePrefix(BROWSE)) },
          FileActions(onFolder = { open(BROWSE + it.id) }, onPlay = ::playFile, onPlayWith = if (players.isEmpty()) null else playing.onPlayWith),
        )
      } else if (screen.startsWith(DRIVE_FOLDER)) {
        val (id, name) = screen.removePrefix(DRIVE_FOLDER).let { it.substringBefore('|') to it.substringAfter('|') }
        DriveFolderScreen(id, name, onFolder = { open("$DRIVE_FOLDER${it.id}|${it.name}") }, onPlay = ::playFile)
      } else if (screen.startsWith(PC)) {
        // As it was when the screen opened: removing it must not close the screen before that is finished.
        val pc = remember { state.pcs.firstOrNull { PC + it.id == screen } }
        if (pc != null) ConnectionScreen(pc.copy(folders = state.pcs.firstOrNull { it.id == pc.id }?.folders ?: pc.folders), { library.connect(it, isNew = false) }, onRemove = { library.remove(pc.id) }, onFolders = { open(VIDEO_FOLDERS + pc.id) }, onDone = ::back)
        else LaunchedEffect(Unit) { back() }
      } else if (screen.startsWith(VIDEO_FOLDERS)) {
        val pc = remember { library.state.value.pcs.firstOrNull { VIDEO_FOLDERS + it.id == screen } }
        if (pc != null) VideoFoldersScreen(pc, { library.foldersIn(pc, it) }) {
          // Otherwise what another device has chosen meanwhile stays.
          if (it != pc.places) library.lookIn(pc.id, it)
          back()
        } else LaunchedEffect(Unit) { back() }
      } else if (screen.startsWith(FILM)) {
        val film = remember(all, screen) { (all.videos + state.videos).firstOrNull { FILM + it.id == screen } }
        val info = film?.let { movies[it.infoKey] }
        if (film != null) FilmScreen(film, info, all, films, progress, playing)
        else if (!state.isScanning) LaunchedEffect(Unit) { back() }
      } else {
        val folder = remember(state.drives, screen) { state.folder(screen) }
        if (folder != null) {
          FolderScreen(folder, all, progress, onVideo = ::openFilm)
        } else if (!state.isScanning) {
          // Deleted since it was opened.
          LaunchedEffect(Unit) { back() }
        }
      }
    }
  } }
}
