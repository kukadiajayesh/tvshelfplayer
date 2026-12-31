package com.shelf.tv.play

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import com.shelf.tv.play.data.AllInOne
import com.shelf.tv.play.data.ConfigStore
import com.shelf.tv.play.data.LibraryRepository
import com.shelf.tv.play.data.LibraryState
import com.shelf.tv.play.data.ProgressStore
import com.shelf.tv.play.data.SavedLibrary
import com.shelf.tv.play.data.ThumbnailLoader
import com.shelf.tv.play.gdrive.DriveState
import com.shelf.tv.play.gdrive.DriveStatus
import com.shelf.tv.play.gdrive.GoogleDrive
import com.shelf.tv.play.movies.ArtLoader
import com.shelf.tv.play.movies.Gemini
import com.shelf.tv.play.movies.MovieInfoRepository
import com.shelf.tv.play.movies.Subjects
import com.shelf.tv.play.movies.TitleStore
import com.shelf.tv.play.movies.Tmdb
import com.shelf.tv.play.player.OtherPlayers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ShelfTvPlayApp : Application() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  val library by lazy { LibraryRepository(ConfigStore(this), SavedLibrary(filesDir.resolve("pc-library")), scope) }
  val progress by lazy { ProgressStore(this) }
  val drive by lazy { GoogleDrive(this, SavedLibrary(filesDir.resolve("drive-library")), scope) }
  /** The drives of all PCs with Google Drive as one more. */
  val everything: StateFlow<LibraryState> by lazy {
    fun merge(pc: LibraryState, drive: DriveState) = pc.copy(
      drives = pc.drives + listOfNotNull(drive.drive),
      isDriveLoading = drive.status == DriveStatus.Loading,
      driveProblem = when (val status = drive.status) {
        is DriveStatus.Problem -> status.message
        is DriveStatus.SignedOut -> "Google Drive needs you to sign in again.".takeIf { status.wasConnected }
        else -> null
      },
    )
    combine(library.state, drive.state, ::merge)
      .stateIn(scope, SharingStarted.Eagerly, merge(library.state.value, drive.state.value))
  }
  val thumbnails by lazy { ThumbnailLoader(cacheDir.resolve("stills"), drive) { share, path -> library.open(share, path) } }

  val otherPlayers by lazy { OtherPlayers(this, { share, path -> library.open(share, path) }, drive) }
  /** Whether the viewer sees the collection now, and not a player or another app. */
  @Volatile var isInFront = false

  val art by lazy { ArtLoader(cacheDir.resolve("art")) }
  val movies by lazy {
    val titles = getSharedPreferences("clean-titles", MODE_PRIVATE)
    MovieInfoRepository(
      getSharedPreferences("movie-info", MODE_PRIVATE),
      TitleStore({ titles.getString(it, null) }, { answers -> titles.edit { answers.forEach { (name, answer) -> putString(name, answer) } } }),
      BuildConfig.GEMINI_KEY.takeIf { it.isNotEmpty() }?.let(::Gemini),
      BuildConfig.TMDB_TOKEN.takeIf { it.isNotEmpty() }?.let(::Tmdb),
    )
  }

  override fun onCreate() {
    super.onCreate()
    scope.launch {
      // Every change of the collection may bring new films. The newest state is all that counts.
      everything.distinctUntilChangedBy { it.drives }.collectLatest { movies.lookUp(Subjects.of(AllInOne(it))) }
    }
    // Stills from before SoftwareFrame, some of them with green stripes.
    scope.launch(Dispatchers.IO) { cacheDir.resolve("thumbnails").deleteRecursively() }
  }
}

val Context.app get() = applicationContext as ShelfTvPlayApp
