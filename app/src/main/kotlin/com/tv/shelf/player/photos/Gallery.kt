package com.tv.shelf.player.photos

import android.os.SystemClock
import com.tv.shelf.player.data.LibraryRepository
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.gdrive.DriveTree
import com.tv.shelf.player.gdrive.GoogleDrive
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** [silent] has the names of the PCs that did not answer, and [refused] what did not let the app in. */
data class GalleryState(val albums: List<Album> = emptyList(), val isLooking: Boolean = false, val silent: List<String> = emptyList(), val refused: List<String> = emptyList())

/**
 * All albums of all PCs, and what was picked or chosen in Google Photos. Starts with what was there the last time. The PCs are
 * only looked for once the viewer opens the gallery, and not again for a while.
 */
class Gallery(private val library: LibraryRepository, val google: GooglePhotos, val albums: GoogleAlbums, drive: GoogleDrive, private val saved: SavedAlbums, private val scope: CoroutineScope, cache: File) {
  // Until the saved albums are there. Nobody should take that moment for an empty gallery.
  private val mutableState = MutableStateFlow(GalleryState(isLooking = true))
  val state: StateFlow<GalleryState> = mutableState
  val loader = PhotoLoader(cache) { photo, side ->
    when (photo.share) {
      PICKED_SHARE -> withContext(Dispatchers.IO) { File(photo.path).readBytes() }
      LINKED_SHARE -> albums.read(photo, side)
      DriveTree.SHARE -> drive.read(photo.path)
      else -> library.read(photo.share, photo.path, LARGEST)
    }
  }
  private var look: Job? = null
  private var lookedAt = 0L
  private var restMs = STALE_MS
  /** The PCs as they were when it last looked. Another password or address may change everything. */
  private var lookedOn = emptyList<PcConfig>()

  private val owners get() = library.state.value.pcs.associate { it.id to it.owner }
  private val opening = scope.launch(Dispatchers.IO) {
    val before = saved.load(owners)
    mutableState.update { s -> s.copy(albums = sorted(s.albums + before.filter { album -> s.albums.none { it.id == album.id } }), isLooking = look != null) }
  }

  init {
    scope.launch {
      combine(google.album, albums.albums) { picked, linked -> listOfNotNull(picked) + linked }
        .collect { fromGoogle -> mutableState.update { s -> s.copy(albums = sorted(s.albums.filter { !it.isFromGoogle } + fromGoogle)) } }
    }
  }

  fun refreshIfStale() {
    albums.refreshIfStale()
    if (library.state.value.pcs != lookedOn) refresh(isAsked = false)
    else if (look?.isActive != true && (lookedAt == 0L || SystemClock.elapsedRealtime() - lookedAt > restMs)) refresh(isAsked = false)
  }

  /** Photos may have come or gone. The next time somebody opens the gallery, it looks again. */
  fun forget() { lookedAt = 0L }

  /** [isAsked] if the viewer wants it: then it also looks for newly shared drives. */
  fun refresh(isAsked: Boolean = true) {
    if (isAsked) albums.refreshIfStale(isAsked = true)
    look?.cancel()
    val sources = library.sources(isFresh = isAsked)
    lookedOn = library.state.value.pcs
    val ids = lookedOn.map { it.id }.toSet()
    // Marked right away, so nobody takes the moment before it starts for the end.
    mutableState.update { s -> s.copy(isLooking = true, silent = emptyList(), refused = emptyList(), albums = s.albums.filter { it.isFromGoogle || library.pcOf(it.share) in ids }) }
    look = scope.launch {
      // What is gone by now has to be there first.
      opening.join()
      withContext(Dispatchers.IO) { loader.tidy() }
      val answered = coroutineScope {
        sources.map { (pc, files) ->
          async {
            // Said at once: the others may take long.
            fun failed(e: IOException?, what: String = pc.label): Boolean {
              ensureActive()
              mutableState.update { if (e == null || library.isRefusal(e)) it.copy(refused = it.refused + what) else it.copy(silent = it.silent + what) }
              return false
            }
            // Without the password it would only be turned down.
            if (pc.needsPassword) return@async failed(null)
            val found = mutableSetOf<String>()
            try {
              runInterruptible(Dispatchers.IO) {
                val scanner = PhotoScanner(files)
                files.shareNames().forEach { share ->
                  try {
                    scanner.scan(share) { album ->
                      this@async.ensureActive()
                      found += album.id
                      show(album)
                    }
                  } catch (e: IOException) {
                    // The PC refused this one drive. Anything else means the PC itself is gone.
                    if (!library.isRefusal(e)) throw e
                    failed(e, "${PcShare.name(share)} on ${pc.label}")
                  }
                }
              }
              // What was there before and is not any more.
              mutableState.update { s -> s.copy(albums = s.albums.filter { library.pcOf(it.share) != pc.id || it.id in found }) }
              true
            } catch (e: IOException) {
              failed(e)
            }
          }
        }.awaitAll()
      }
      mutableState.update { it.copy(isLooking = false) }
      withContext(Dispatchers.IO) { saved.save(mutableState.value.albums, owners) }
      lookedAt = SystemClock.elapsedRealtime()
      // Sooner again if something was missing, but not every time the viewer comes back from an album.
      restMs = if (answered.all { it }) STALE_MS else STALE_MS / 10
    }
  }

  private fun show(album: Album) = mutableState.update { s ->
    s.copy(albums = sorted(s.albums.filter { it.id != album.id } + album))
  }

  private fun sorted(albums: List<Album>) = albums.sortedWith(compareByDescending<Album> { it.newest }.thenBy { it.name })

  private companion object {
    const val STALE_MS = 10 * 60_000L
    const val LARGEST = 80_000_000
  }
}
