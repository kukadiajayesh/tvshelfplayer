package com.tv.shelf.player

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.core.content.edit
import com.tv.shelf.player.account.Account
import com.tv.shelf.player.account.LaterTable
import com.tv.shelf.player.account.PcsTable
import com.tv.shelf.player.account.ProgressTable
import com.tv.shelf.player.account.SettingsTable
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.ConfigStore
import com.tv.shelf.player.data.LibraryRepository
import com.tv.shelf.player.data.ProgressStore
import com.tv.shelf.player.data.SavedLibrary
import com.tv.shelf.player.data.ThumbnailLoader
import com.tv.shelf.player.files.Explorer
import com.tv.shelf.player.gdrive.GoogleDrive
import com.tv.shelf.player.movies.ArtLoader
import com.tv.shelf.player.movies.Gemini
import com.tv.shelf.player.movies.MovieInfoRepository
import com.tv.shelf.player.movies.Subjects
import com.tv.shelf.player.movies.TitleStore
import com.tv.shelf.player.movies.Tmdb
import com.tv.shelf.player.photos.Gallery
import com.tv.shelf.player.photos.GoogleAlbums
import com.tv.shelf.player.photos.GooglePhotos
import com.tv.shelf.player.photos.SavedAlbums
import com.tv.shelf.player.player.OtherPlayers
import com.tv.shelf.player.torrent.Torrents
import com.tv.shelf.player.torrent.WatchLater
import com.tv.shelf.player.ui.LookChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

class TvShelfPlayerApp : Application() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  val library by lazy { LibraryRepository(ConfigStore(this), SavedLibrary(filesDir.resolve("pc-library")), scope) }
  val progress by lazy { ProgressStore(this) }
  val drive by lazy { GoogleDrive(this, scope) }
  val thumbnails by lazy { ThumbnailLoader(cacheDir.resolve("stills"), drive) { share, path -> library.open(share, path) } }

  val look by lazy { LookChoice(getSharedPreferences("looks", MODE_PRIVATE)) }
  val gallery by lazy { Gallery(library, GooglePhotos(this, filesDir.resolve("google-photos"), scope), GoogleAlbums(this, filesDir.resolve("google-albums.json"), scope), drive, SavedAlbums(filesDir.resolve("photo-albums")), scope, cacheDir.resolve("photos")) }
  val explorer by lazy { Explorer(this, library, progress, gallery, drive, torrents, scope) }
  val account by lazy {
    // It can be opened now as well, or belongs to somebody else.
    Account(this, scope, onSignIn = { drive.refresh() }) { memory ->
      val pcs = PcsTable(library, memory)
      listOf(SettingsTable(this, memory), pcs, LaterTable(watchLater, memory), ProgressTable(progress, pcs, memory))
    }
  }
  val watchLater by lazy { WatchLater(this, scope) }
  val torrents by lazy { Torrents(this, scope, watchLater) }
  /** How many of the app's screens are in front: Home, the player, or both for a moment. */
  private var visible = 0

  val otherPlayers by lazy { OtherPlayers(this, { share, path -> library.open(share, path) }, drive, torrents) }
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
    // Before anything is drawn, whichever screen Android opens first.
    look
    account.start()
    // Reads the saved albums, so that they are there when somebody opens the photos.
    scope.launch { gallery }
    registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
      override fun onActivityStarted(activity: Activity) { if (visible++ == 0) torrents.pause(false) }
      override fun onActivityStopped(activity: Activity) { if (--visible == 0) torrents.pause(true) }
      override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
      override fun onActivityResumed(activity: Activity) {}
      override fun onActivityPaused(activity: Activity) {}
      override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
      override fun onActivityDestroyed(activity: Activity) {}
    })
    scope.launch {
      // Every change of the collection may bring new films. The newest state is all that counts.
      library.state.distinctUntilChangedBy { it.drives }.collectLatest { movies.lookUp(Subjects.of(AllInOne(it))) }
    }
    // Stills from before SoftwareFrame, some of them with green stripes.
    scope.launch(Dispatchers.IO) { cacheDir.resolve("thumbnails").deleteRecursively() }
    // The list of all files in Google Drive, from when the app still searched it.
    scope.launch(Dispatchers.IO) { filesDir.resolve("drive-library").deleteRecursively() }
  }
}

val Context.app get() = applicationContext as TvShelfPlayerApp
