package com.shelf.tv.play.data

import android.os.SystemClock
import com.shelf.tv.play.smb.DownloadsScanner
import com.shelf.tv.play.smb.SmbPool
import com.shelf.tv.play.smb.apiStatus
import com.shelf.tv.play.smb.causes
import com.hierynomus.mserref.NtStatus
import com.rapid7.client.dcerpc.RPCException
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

data class LibraryState(
  val config: PcConfig,
  val drives: List<Drive> = emptyList(),
  val isScanning: Boolean = false,
  /** Set when the last scan failed as a whole. Drives from an earlier scan stay available. */
  val error: String? = null,
  /** How the last finished scan went. Unlike [error], it stays while a new scan runs. */
  val isPcReachable: Boolean = true,
  val isDriveLoading: Boolean = false,
  val driveProblem: String? = null,
  /** Drives that could not be opened, with the reason. */
  val skipped: List<String> = emptyList(),
) {
  val videos: List<Video> by lazy { drives.flatMap { it.downloads.allVideos() } }

  fun folder(id: String): Folder? = drives.firstNotNullOfOrNull { it.downloads.find(id) }

  /** The rest of a series folder plays on by itself; loose files in Downloads do not. */
  fun queueFor(video: Video): List<Video> {
    val parent = drives.firstNotNullOfOrNull { it.downloads.parentOf(video) }
    val isDriveRoot = drives.any { it.downloads.id == parent?.id }
    if (parent == null || isDriveRoot) return listOf(video)
    // Videos lifted out of their own folders (see DownloadsScanner) are separate films, not episodes.
    return parent.videos.filter { it.directory == video.directory }
  }
}

class LibraryRepository(private val store: ConfigStore, private val saved: SavedLibrary, private val scope: CoroutineScope) {
  // Starts with what the last scan found; the first refresh brings it up to date.
  private val mutableState = MutableStateFlow(store.load().let { LibraryState(it, saved.load(it.owner)) })
  val state: StateFlow<LibraryState> = mutableState

  @Volatile var smb = SmbPool(mutableState.value.config)
    private set
  private var scan: Job? = null
  private var lastScanAt = 0L

  /** Scans when nothing has been loaded yet or the list is old. Cheap to call often. */
  fun refreshIfStale() {
    val old = lastScanAt == 0L || SystemClock.elapsedRealtime() - lastScanAt > STALE_MS
    if (old && scan?.isActive != true) refresh()
  }

  fun refresh() {
    val config = mutableState.value.config
    if (!config.isComplete) return
    scan?.cancel()
    if (config.needsPassword) {
      mutableState.update { it.copy(isScanning = false, error = "Choose Connection and enter the password for ${config.username}.", isPcReachable = false) }
      return
    }
    scan = scope.launch {
      mutableState.update { it.copy(isScanning = true, error = null) }
      try {
        val (drives, skipped) = scan(smb)
        mutableState.update { it.copy(drives = drives, skipped = skipped, isScanning = false, isPcReachable = true) }
        lastScanAt = SystemClock.elapsedRealtime()
        withContext(Dispatchers.IO) { saved.save(config.owner, drives) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        mutableState.update { it.copy(isScanning = false, error = explain(e, config), isPcReachable = false) }
      }
    }
  }

  /** Call when a video could not be read, so other copies are used until a scan works again. */
  fun markUnreachable() = mutableState.update { it.copy(isPcReachable = false) }

  /** Tries [config] and keeps it only if it works. Returns what went wrong, or null. */
  suspend fun connect(config: PcConfig): String? {
    val pool = SmbPool(config)
    try {
      val (drives, skipped) = scan(pool)
      scan?.cancel()
      withContext(Dispatchers.IO) {
        store.save(config)
        saved.save(config.owner, drives)
      }
      val old = smb
      smb = pool
      lastScanAt = SystemClock.elapsedRealtime()
      mutableState.value = LibraryState(config, drives, skipped = skipped)
      scope.launch(Dispatchers.IO) { old.close() }
      return null
    } catch (e: Exception) {
      scope.launch(Dispatchers.IO) { pool.close() }
      if (e is CancellationException) throw e
      return explain(e, config)
    }
  }

  private suspend fun scan(pool: SmbPool): Pair<List<Drive>, List<String>> = coroutineScope {
    val shares = runInterruptible(Dispatchers.IO) { pool.shareNames() }
    if (shares.isEmpty()) throw LibraryException("The PC answered, but it is not sharing any drives with this account.")
    val scanner = DownloadsScanner(pool)
    val results = shares.map { share ->
      async {
        share to try {
          Result.success(runInterruptible(Dispatchers.IO) { scanner.scan(share) })
        } catch (e: IOException) {
          // The PC refused this one drive. Anything else means the PC itself is gone.
          if (e.apiStatus() == null) throw e
          Result.failure(e)
        }
      }
    }.awaitAll()

    val drives = results.mapNotNull { it.second.getOrNull() }
    val skipped = results.filter { it.second.isFailure }.map { (share, result) ->
      val denied = result.exceptionOrNull()?.apiStatus() == NtStatus.STATUS_ACCESS_DENIED
      "$share (${if (denied) "no permission" else "could not open"})"
    }
    if (drives.isEmpty()) {
      throw LibraryException(
        "Connected, but found no Downloads folder on: ${shares.joinToString()}." +
          if (skipped.isEmpty()) "" else " Could not open: ${skipped.joinToString()}."
      )
    }
    drives to skipped
  }

  private fun explain(e: Exception, config: PcConfig): String {
    val status = e.apiStatus()
    return when {
      e is LibraryException -> e.message!!
      status in BAD_LOGIN -> "${config.host} did not accept that username and password."
      status == NtStatus.STATUS_ACCESS_DENIED || e.causes().any { it is RPCException } ->
        "${config.host} refused to list its drives. Check the account, or type the share names under Connection."
      e.causes().any { it is UnknownHostException } ->
        "No PC called “${config.host}” was found. Try its IP address instead, such as 192.168.1.20."
      status != null -> "${config.host} answered with an error (${status.name})."
      else -> "Can't reach ${config.host}. Check that the PC is awake, on the same network, and has file sharing turned on."
    }
  }

  private class LibraryException(message: String) : IOException(message)

  private companion object {
    const val STALE_MS = 5 * 60_000L
    val BAD_LOGIN = setOf(
      NtStatus.STATUS_LOGON_FAILURE,
      NtStatus.STATUS_PASSWORD_EXPIRED,
      NtStatus.STATUS_ACCOUNT_DISABLED,
      NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED,
    )
  }
}
