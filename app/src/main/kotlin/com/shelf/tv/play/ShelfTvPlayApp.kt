package com.shelf.tv.play

import android.app.Application
import android.content.Context
import com.shelf.tv.play.data.ConfigStore
import com.shelf.tv.play.data.LibraryRepository
import com.shelf.tv.play.data.LibraryState
import com.shelf.tv.play.data.ProgressStore
import com.shelf.tv.play.data.SavedLibrary
import com.shelf.tv.play.data.ThumbnailLoader
import com.shelf.tv.play.gdrive.DriveState
import com.shelf.tv.play.gdrive.DriveStatus
import com.shelf.tv.play.gdrive.GoogleDrive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ShelfTvPlayApp : Application() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  val library by lazy { LibraryRepository(ConfigStore(this), SavedLibrary(filesDir.resolve("pc-library")), scope) }
  val progress by lazy { ProgressStore(this) }
  val drive by lazy { GoogleDrive(this, SavedLibrary(filesDir.resolve("drive-library")), scope) }
  /** The PC's drives with Google Drive as one more. */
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
  val thumbnails by lazy { ThumbnailLoader(cacheDir.resolve("stills"), drive) { library.smb } }

  override fun onCreate() {
    super.onCreate()
    // Stills from before SoftwareFrame, some of them with green stripes.
    scope.launch(Dispatchers.IO) { cacheDir.resolve("thumbnails").deleteRecursively() }
  }
}

val Context.app get() = applicationContext as ShelfTvPlayApp
