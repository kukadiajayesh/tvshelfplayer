package com.tv.shelf.player.gdrive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import com.tv.shelf.player.data.NaturalOrder
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.files.Kind
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.json.JSONException
import org.json.JSONObject

sealed interface DriveStatus {
  data object Loading : DriveStatus
  data object Ready : DriveStatus
  /** The viewer has to pick a Google account or agree first; [prompt] opens Google's own screen for it. */
  data class SignedOut(val prompt: PendingIntent) : DriveStatus
  data class Problem(val message: String) : DriveStatus
}

/**
 * The viewer's Google Drive, with a Google account that is already on the TV. It is not searched: each folder is only asked
 * for when somebody opens it. Google Play services keeps the sign-in; the app itself stores no token.
 */
class GoogleDrive(context: Context, private val scope: CoroutineScope) {
  private val google = GoogleAccess(context, READ_ONLY, "Google Drive")
  private val mutableStatus = MutableStateFlow<DriveStatus>(DriveStatus.Loading)
  val status: StateFlow<DriveStatus> = mutableStatus
  private var check: Job? = null
  private var checkedAt = 0L
  /** What was in the folders when somebody last looked, so that going back does not take time. */
  private val listings = ConcurrentHashMap<String, List<DriveFile>>()

  /** Finds out whether the app may read the Drive, if that is not known yet or long ago. Cheap to call often. */
  fun refreshIfStale() {
    val isOld = checkedAt == 0L || SystemClock.elapsedRealtime() - checkedAt > STALE_MS
    if ((isOld || mutableStatus.value != DriveStatus.Ready) && check?.isActive != true) refresh()
  }

  fun refresh() {
    check?.cancel()
    check = scope.launch {
      if (mutableStatus.value != DriveStatus.Ready) mutableStatus.value = DriveStatus.Loading
      // The next account may be another one.
      listings.clear()
      if (list(DriveTree.ROOT).isSuccess) checkedAt = SystemClock.elapsedRealtime()
    }
  }

  fun known(folder: String): List<DriveFile>? = listings[folder]

  /** Everything right in [folder], the folders first. What goes wrong has a message for the viewer, and [status] knows it too. */
  suspend fun list(folder: String): Result<List<DriveFile>> = try {
    val files = runInterruptible(Dispatchers.IO) { ask(folder) }
    listings[folder] = files
    mutableStatus.value = DriveStatus.Ready
    Result.success(files)
  } catch (e: SignInNeeded) {
    currentCoroutineContext().ensureActive()
    listings.clear()
    mutableStatus.value = DriveStatus.SignedOut(e.prompt)
    Result.failure(IOException("Google Drive needs you to sign in again."))
  } catch (e: IOException) {
    // A newer look interrupts this one; that is not a problem to show.
    currentCoroutineContext().ensureActive()
    failed(if (e is HttpError && e.status == 404) "This folder is not there any more." else google.explain(e), isGone = e is HttpError && e.status == 404)
  } catch (e: JSONException) {
    failed("Google Drive sent an answer this app does not understand.")
  }

  /** Once it has worked, a single folder that fails says so itself. */
  private fun failed(message: String, isGone: Boolean = false): Result<List<DriveFile>> {
    if (!isGone && mutableStatus.value != DriveStatus.Ready) mutableStatus.value = DriveStatus.Problem(message)
    return Result.failure(IOException(message))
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

  /** All of a file, from the path of a video or photo. */
  suspend fun read(path: String): ByteArray = runInterruptible(Dispatchers.IO) { get(mediaUri(path).toString()) }

  private fun ask(folder: String): List<DriveFile> = buildList {
    var page: String? = null
    do {
      val url = Uri.parse(FILES).buildUpon()
        .appendQueryParameter("q", "'${folder.filter { it.isLetterOrDigit() || it in "-_" }}' in parents and trashed = false")
        .appendQueryParameter("fields", "nextPageToken,files(id,name,mimeType,parents,size,createdTime,thumbnailLink,shortcutDetails(targetId,targetMimeType))")
        .appendQueryParameter("pageSize", "1000")
        .apply { page?.let { appendQueryParameter("pageToken", it) } }
        .build()
      val answer = JSONObject(get(url.toString()).decodeToString())
      val files = answer.getJSONArray("files")
      for (i in 0 until files.length()) add(files.getJSONObject(i).toDriveFile())
      page = answer.optString("nextPageToken").ifEmpty { null }
    } while (page != null)
  }.sortedWith(compareByDescending<DriveFile> { it.kind == Kind.Folder }.thenBy(NaturalOrder) { it.name })

  private fun JSONObject.toDriveFile() = DriveFile(
    // A shortcut stands for what it leads to.
    id = optJSONObject("shortcutDetails")?.optString("targetId")?.ifEmpty { null } ?: getString("id"),
    name = getString("name"),
    mimeType = optJSONObject("shortcutDetails")?.optString("targetMimeType")?.ifEmpty { null } ?: getString("mimeType"),
    parentId = optJSONArray("parents")?.optString(0),
    sizeBytes = optLong("size"),
    modifiedMillis = runCatching { Instant.parse(getString("createdTime")).toEpochMilli() }.getOrDefault(0),
    thumbnailUrl = optString("thumbnailLink").ifEmpty { null },
  )

  private fun get(url: String): ByteArray = google.fetch(url)

  companion object {
    private const val STALE_MS = 5 * 60_000L
    private const val FILES = "https://www.googleapis.com/drive/v3/files"
    const val READ_ONLY = "https://www.googleapis.com/auth/drive.readonly"

    fun mediaUri(path: String): Uri =
      Uri.parse(FILES).buildUpon().appendPath(DriveTree.fileId(path)).appendQueryParameter("alt", "media").build()
  }
}
