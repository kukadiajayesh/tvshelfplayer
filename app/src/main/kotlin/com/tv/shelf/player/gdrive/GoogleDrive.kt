package com.tv.shelf.player.gdrive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import android.os.SystemClock
import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.SavedLibrary
import com.tv.shelf.player.data.Video
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

sealed interface DriveStatus {
  data object Loading : DriveStatus
  data object Ready : DriveStatus
  /** The viewer has to pick a Google account or agree first; [prompt] opens Google's own screen for it. */
  data class SignedOut(val prompt: PendingIntent, val wasConnected: Boolean) : DriveStatus
  data class Problem(val message: String) : DriveStatus
}

/** [drive] stays available while looking again, and when only that failed. */
data class DriveState(val drive: Drive? = null, val status: DriveStatus = DriveStatus.Loading)

/**
 * Reads the viewer's Google Drive with a Google account that is already on the TV.
 * Google Play services keeps the sign-in; the app itself stores no token.
 */
class GoogleDrive(context: Context, private val saved: SavedLibrary, private val scope: CoroutineScope) {
  private val google = GoogleAccess(context, READ_ONLY, "Google Drive")
  private val mutableState = MutableStateFlow(DriveState(saved.load(OWNER).firstOrNull()))
  val state: StateFlow<DriveState> = mutableState
  private val prefs = context.getSharedPreferences("google-drive", Context.MODE_PRIVATE)
  private var scan: Job? = null
  private var lastScanAt = 0L

  /** Looks when nothing has been loaded yet or the list is old. Cheap to call often. */
  fun refreshIfStale() {
    val old = lastScanAt == 0L || SystemClock.elapsedRealtime() - lastScanAt > STALE_MS
    if (old && scan?.isActive != true) refresh()
  }

  fun refresh() {
    scan?.cancel()
    scan = scope.launch {
      mutableState.update { it.copy(status = DriveStatus.Loading) }
      try {
        val drive = runInterruptible(Dispatchers.IO) { DriveTree.build(listFiles(), rootId()) }
        mutableState.value = DriveState(drive, DriveStatus.Ready)
        lastScanAt = SystemClock.elapsedRealtime()
        prefs.edit { putBoolean(CONNECTED, true) }
        withContext(Dispatchers.IO) { saved.save(OWNER, listOf(drive)) }
      } catch (e: SignInNeeded) {
        ensureActive()
        // The next account may be another one.
        withContext(Dispatchers.IO) { saved.clear() }
        mutableState.value = DriveState(null, DriveStatus.SignedOut(e.prompt, prefs.getBoolean(CONNECTED, false)))
      } catch (e: IOException) {
        // A newer refresh interrupts this one; that is not a problem to show.
        ensureActive()
        mutableState.update { it.copy(status = DriveStatus.Problem(google.explain(e))) }
      } catch (e: JSONException) {
        ensureActive()
        mutableState.update { it.copy(status = DriveStatus.Problem("Google Drive sent an answer this app does not understand.")) }
      }
    }
  }

  fun signInProblem(data: Intent?): String? = google.signInProblem(data)
  fun token(): String = google.token()
  fun forget(token: String) = google.forget(token)
  fun <T> withToken(isExpired: (IOException) -> Boolean, request: (String) -> T): T = google.withToken(isExpired, request)

  /** Null when Drive has no still for the video. Blocks. */
  fun thumbnail(video: Video, width: Int): ByteArray? {
    // Drive ends these links with the size it suggests, such as "=s220".
    val url = video.thumbnailUrl?.replace(Regex("=s\\d+$"), "=s$width") ?: return null
    val uri = Uri.parse(url)
    // The token must never go to anyone but Google.
    if (uri.scheme != "https" || uri.host?.endsWith(".googleusercontent.com") != true) return null
    return get(url)
  }

  private fun rootId(): String = JSONObject(get("$FILES/root?fields=id").decodeToString()).getString("id")

  /** Everything at once: asking folder by folder would take minutes on a large Drive. */
  private fun listFiles(): List<DriveFile> = buildList {
    var page: String? = null
    do {
      val url = Uri.parse(FILES).buildUpon()
        .appendQueryParameter("q", "trashed = false and not mimeType contains 'image/' and not mimeType contains 'audio/'")
        .appendQueryParameter("fields", "nextPageToken,files(id,name,mimeType,parents,size,createdTime,thumbnailLink)")
        .appendQueryParameter("pageSize", "1000")
        .apply { page?.let { appendQueryParameter("pageToken", it) } }
        .build()
      val answer = JSONObject(get(url.toString()).decodeToString())
      val files = answer.getJSONArray("files")
      for (i in 0 until files.length()) add(files.getJSONObject(i).toDriveFile())
      page = answer.optString("nextPageToken").ifEmpty { null }
    } while (page != null)
  }

  private fun JSONObject.toDriveFile() = DriveFile(
    id = getString("id"),
    name = getString("name"),
    mimeType = getString("mimeType"),
    parentId = optJSONArray("parents")?.optString(0),
    sizeBytes = optLong("size"),
    // The upload; an old film added today belongs under "Recently added".
    modifiedMillis = runCatching { Instant.parse(getString("createdTime")).toEpochMilli() }.getOrDefault(0),
    thumbnailUrl = optString("thumbnailLink").ifEmpty { null },
  )

  private fun get(url: String): ByteArray = google.fetch(url)

  companion object {
    private const val OWNER = "google-drive"
    private const val CONNECTED = "connected"
    private const val STALE_MS = 5 * 60_000L
    private const val FILES = "https://www.googleapis.com/drive/v3/files"
    private const val READ_ONLY = "https://www.googleapis.com/auth/drive.readonly"

    fun mediaUri(path: String): Uri =
      Uri.parse(FILES).buildUpon().appendPath(DriveTree.fileId(path)).appendQueryParameter("alt", "media").build()
  }
}
