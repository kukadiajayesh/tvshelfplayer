package com.tv.shelf.player.gdrive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import android.os.SystemClock
import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.SavedLibrary
import com.tv.shelf.player.data.Video
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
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
  private val client = Identity.getAuthorizationClient(context)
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
        mutableState.update { it.copy(status = DriveStatus.Problem(explain(e))) }
      } catch (e: JSONException) {
        ensureActive()
        mutableState.update { it.copy(status = DriveStatus.Problem("Google Drive sent an answer this app does not understand.")) }
      }
    }
  }

  /** Call with what Google's sign-in screen returned. Null when it worked, or else what went wrong. */
  fun signInProblem(data: Intent?): String? = if (data == null) CANCELLED else try {
    client.getAuthorizationResultFromIntent(data)
    null
  } catch (e: ApiException) {
    if (e.statusCode == CommonStatusCodes.CANCELED) CANCELLED else explain(IOException(e))
  }

  /** A valid access token. Blocks. */
  fun token(): String {
    val result = await(client.authorize(AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(READ_ONLY))).build()))
    if (result.hasResolution()) throw SignInNeeded(result.pendingIntent ?: throw IOException("Google returned no sign-in screen"))
    return result.accessToken ?: throw IOException("Google returned no access token")
  }

  /** Makes the next [token] a new one, after Google turned [token] down. Blocks. */
  fun forget(token: String) {
    await(client.clearToken(ClearTokenRequest.builder().setToken(token).build()))
  }

  /** Runs [request] with a token, and once more with a new token if Google says the first has expired. Blocks. */
  fun <T> withToken(isExpired: (IOException) -> Boolean, request: (String) -> T): T {
    val token = token()
    return try {
      request(token)
    } catch (e: IOException) {
      if (!isExpired(e)) throw e
      forget(token)
      request(token())
    }
  }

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

  private fun get(url: String): ByteArray = withToken({ it is HttpError && it.status == 401 }) { token ->
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = TIMEOUT_MS
      connection.readTimeout = TIMEOUT_MS
      connection.setRequestProperty("Authorization", "Bearer $token")
      if (connection.responseCode != 200) {
        throw HttpError(connection.responseCode, connection.errorStream?.use { it.readBytes().decodeToString() }.orEmpty())
      }
      connection.inputStream.use { it.readBytes() }
    } finally {
      connection.disconnect()
    }
  }

  private fun <T> await(task: Task<T>): T = try {
    Tasks.await(task, 30, TimeUnit.SECONDS)
  } catch (e: ExecutionException) {
    throw IOException(e.cause ?: e)
  } catch (e: TimeoutException) {
    throw IOException(e)
  } catch (e: InterruptedException) {
    // Players and screens stop a load this way; it is not a failure.
    Thread.currentThread().interrupt()
    throw InterruptedIOException().also { it.initCause(e) }
  }

  private fun explain(e: IOException): String {
    val api = e.cause as? ApiException
    return when {
      e is HttpError && ("accessNotConfigured" in e.body || "SERVICE_DISABLED" in e.body) ->
        "The Google Drive API is not turned on in this app's Google Cloud project."
      e is HttpError -> "Google Drive answered with an error (${e.status})."
      api?.statusCode == CommonStatusCodes.DEVELOPER_ERROR ->
        "Google does not recognise this app yet. Register its package name and signing key in Google Cloud."
      api?.statusCode == CommonStatusCodes.NETWORK_ERROR -> "Can't reach Google. Check the internet connection."
      api != null -> "Google sign-in failed on this device (code ${api.statusCode})."
      else -> "Can't reach Google Drive. Check the internet connection."
    }
  }

  class SignInNeeded(val prompt: PendingIntent) : IOException("Not signed in to Google Drive")
  private class HttpError(val status: Int, val body: String) : IOException("HTTP $status")

  companion object {
    private const val OWNER = "google-drive"
    private const val CONNECTED = "connected"
    private const val STALE_MS = 5 * 60_000L
    private const val CANCELLED = "Sign-in was cancelled, or Google does not recognise this app yet."
    private const val FILES = "https://www.googleapis.com/drive/v3/files"
    private const val READ_ONLY = "https://www.googleapis.com/auth/drive.readonly"
    private const val TIMEOUT_MS = 20_000

    fun mediaUri(path: String): Uri =
      Uri.parse(FILES).buildUpon().appendPath(DriveTree.fileId(path)).appendQueryParameter("alt", "media").build()
  }
}
