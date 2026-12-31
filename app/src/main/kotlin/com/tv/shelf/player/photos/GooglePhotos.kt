package com.tv.shelf.player.photos

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import com.tv.shelf.player.gdrive.GoogleAccess
import com.tv.shelf.player.gdrive.HttpError
import com.tv.shelf.player.gdrive.SignInNeeded
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

sealed interface Picking {
  /** Nothing is going on. [news] is how the last time went. */
  data class Idle(val news: String? = null, val isProblem: Boolean = false) : Picking
  data object Starting : Picking
  data class SignedOut(val prompt: PendingIntent) : Picking
  /** The viewer picks photos at [address], here or on another device, signed in with the same account. */
  data class Waiting(val address: String) : Picking
  data class Saving(val done: Int, val count: Int) : Picking
}

/**
 * Brings photos over from Google Photos. Google lets no app look through somebody's photos any more: the viewer picks some in
 * Google Photos itself, and may then get exactly those, for an hour. So they are copied to this device, as large as a screen needs.
 */
class GooglePhotos(context: Context, private val folder: File, private val scope: CoroutineScope) {
  private val google = GoogleAccess(context, PERMISSION, "Google Photos Picker")
  private val mutableState = MutableStateFlow<Picking>(Picking.Idle())
  val state: StateFlow<Picking> = mutableState
  private val mutableAlbum = MutableStateFlow<Album?>(null)
  /** What has been picked so far, or null if nothing. */
  val album: StateFlow<Album?> = mutableAlbum
  private val index = folder.resolve("index.json")
  private var work: Job? = null
  private val opening = scope.launch(Dispatchers.IO) { show(load()) }

  fun signInProblem(data: Intent?) = google.signInProblem(data)

  /** Asks Google for a place to pick photos, waits until the viewer has, and brings them here. */
  fun pick() {
    val before = work
    mutableState.value = Picking.Starting
    work = scope.launch {
      before?.cancelAndJoin()
      opening.join()
      mutableState.value = Picking.Starting
      mutableState.value = try {
        pickAndSave()
      } catch (e: SignInNeeded) {
        ensureActive()
        Picking.SignedOut(e.prompt)
      } catch (e: IOException) {
        ensureActive()
        val isUnknown = e is HttpError && "FAILED_PRECONDITION" in e.body
        Picking.Idle(if (isUnknown) "This account does not seem to have Google Photos yet. Open Google Photos with it once, and try again." else google.explain(e), isProblem = true)
      } catch (e: JSONException) {
        ensureActive()
        Picking.Idle("Google Photos sent an answer this app does not understand.", isProblem = true)
      }
    }
  }

  /** For when the viewer leaves. Photos that are on their way still arrive. */
  fun leave() {
    if (mutableState.value is Picking.Saving) return
    val before = work
    mutableState.value = Picking.Idle()
    work = scope.launch {
      before?.cancelAndJoin()
      // It may have got one step further before it noticed.
      mutableState.value = Picking.Idle()
    }
  }

  /** Deletes the copies on this device. Nothing happens to the photos in Google Photos. */
  fun removeAll() {
    val before = work
    work = scope.launch(Dispatchers.IO) {
      before?.cancelAndJoin()
      opening.join()
      show(emptyList())
      // Only what this class has put there.
      index.delete()
      folder.listFiles { file -> file.name.endsWith(".jpg") || file.name.endsWith(".part") }?.forEach { it.delete() }
      mutableState.value = Picking.Idle()
    }
  }

  private suspend fun pickAndSave(): Picking {
    var session = ask("sessions", "POST", """{"pickingConfig":{"maxItemCount":"$MOST"}}""")
    val id = session.getString("id")
    try {
      mutableState.value = Picking.Waiting(session.getString("pickerUri"))
      val began = SystemClock.elapsedRealtime()
      while (!session.optBoolean("mediaItemsSet")) {
        val rules = session.optJSONObject("pollingConfig")
        val patience = millis(rules?.optString("timeoutIn")) ?: PATIENCE_MS
        if (patience <= 0 || SystemClock.elapsedRealtime() - began > PATIENCE_MS) return Picking.Idle("Nothing was picked in time. Try again when you are ready.", isProblem = true)
        delay((millis(rules?.optString("pollInterval")) ?: 5_000).coerceIn(2_000, 30_000))
        session = try {
          ask("sessions/$id")
        } catch (e: HttpError) {
          // Google may be busy for a moment, but a session that is gone stays gone.
          if (e.status == 429 || e.status >= 500) session else throw e
        } catch (e: SignInNeeded) {
          throw e
        } catch (_: IOException) {
          // On a phone the picker is in front meanwhile, and Android may keep this app from the network.
          session
        }
      }
      // From here on it goes on without the viewer.
      mutableState.value = Picking.Saving(0, 0)
      return save(id)
    } finally {
      // Google keeps only so many of them. It does not matter if this fails.
      scope.launch { runCatching { ask("sessions/$id", "DELETE") } }
    }
  }

  private class Item(val id: String, val name: String, val takenMillis: Long, val address: String) {
    /** Always the same for one photo, so none is here twice. */
    val file = MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("", postfix = ".jpg") { "%02x".format(it) }
  }

  private suspend fun save(session: String): Picking {
    var videos = 0
    val items = mutableListOf<Item>()
    var page = ""
    do {
      val answer = ask("mediaItems?sessionId=${Uri.encode(session)}&pageSize=100${if (page.isEmpty()) "" else "&pageToken=${Uri.encode(page)}"}")
      val some = answer.optJSONArray("mediaItems") ?: JSONArray()
      for (i in 0 until some.length()) {
        val item = some.getJSONObject(i)
        val file = item.getJSONObject("mediaFile")
        if (!file.optString("mimeType").startsWith("image/")) videos++
        else items += Item(item.getString("id"), file.optString("filename").ifEmpty { "Photo" }, runCatching { Instant.parse(item.getString("createTime")).toEpochMilli() }.getOrDefault(0), file.getString("baseUrl"))
      }
      page = answer.optString("nextPageToken")
    } while (page.isNotEmpty())

    val here = mutableAlbum.value?.photos.orEmpty().associateBy { File(it.path).name }
    val missing = items.distinctBy { it.file }.filter { it.file !in here }
    val done = AtomicInteger()
    var failed = 0
    var isFull = false
    mutableState.value = Picking.Saving(0, missing.size)
    withContext(Dispatchers.IO) { folder.mkdirs() }
    // Shown and written down a few at a time, so that nothing is lost if this ends early.
    for (some in missing.chunked(4)) {
      isFull = folder.usableSpace < LEAST_FREE
      if (isFull) break
      val arrived = coroutineScope { some.map { item -> async { copy(item).also { mutableState.value = Picking.Saving(done.incrementAndGet(), missing.size) } } }.awaitAll() }.filterNotNull()
      failed += some.size - arrived.size
      withContext(Dispatchers.IO) { keep(mutableAlbum.value?.photos.orEmpty() + arrived) }
    }
    val news = listOfNotNull(
      if (isFull) "This device is full, so not all photos could be copied." else null,
      if (failed > 0) "$failed of ${missing.size} photos could not be copied. Pick them again to get them." else null,
      if (videos > 0) "Videos were left out." else null,
      if (items.isNotEmpty() && missing.isEmpty()) "These photos are here already." else null,
    ).joinToString(" ")
    return Picking.Idle(news.ifEmpty { null }, isProblem = isFull || failed > 0)
  }

  /** Null if it did not work. */
  private suspend fun copy(item: Item): Photo? = try {
    val address = Uri.parse(item.address)
    // The token must never go to anyone but Google.
    if (address.scheme != "https" || address.host?.endsWith(".googleusercontent.com") != true) throw IOException("Not an address of Google")
    runInterruptible(Dispatchers.IO) {
      val bytes = google.fetch("${item.address}=w$SIDE-h$SIDE")
      val file = folder.resolve(item.file)
      val partial = File(file.path + ".part")
      partial.writeBytes(bytes)
      if (!partial.renameTo(file)) throw IOException("Could not keep ${file.name}")
      Photo(PICKED_SHARE, file.path, bytes.size.toLong(), item.takenMillis, item.name)
    }
  } catch (_: IOException) {
    null
  }

  private suspend fun ask(what: String, method: String = "GET", json: String? = null): JSONObject =
    runInterruptible(Dispatchers.IO) { JSONObject(google.fetch("$API/$what", method, json).decodeToString().ifBlank { "{}" }) }

  private fun show(photos: List<Photo>) {
    mutableAlbum.value = if (photos.isEmpty()) null else Album(PICKED_SHARE, "", "Google Photos", photos.sortedByDescending { it.modifiedMillis })
  }

  private fun keep(photos: List<Photo>) {
    val list = JSONArray()
    photos.forEach { list.put(JSONObject().put("file", File(it.path).name).put("name", it.name).put("taken", it.modifiedMillis)) }
    val partial = File(index.path + ".part")
    partial.writeText(list.toString())
    if (!partial.renameTo(index)) throw IOException("Could not keep the list of photos")
    show(photos)
  }

  private fun load(): List<Photo> = try {
    val list = JSONArray(index.readText())
    List(list.length()) { list.getJSONObject(it) }.mapNotNull {
      val file = folder.resolve(it.getString("file"))
      if (file.exists()) Photo(PICKED_SHARE, file.path, file.length(), it.getLong("taken"), it.getString("name")) else null
    }
  } catch (_: IOException) {
    emptyList()
  } catch (_: JSONException) {
    emptyList()
  }

  internal companion object {
    private const val API = "https://photospicker.googleapis.com/v1"
    private const val PERMISSION = "https://www.googleapis.com/auth/photospicker.mediaitems.readonly"
    /** At once. Each takes up about 1 MB here. */
    private const val MOST = 500
    /** Sharp enough on a 4K TV, where a photo rarely fills the whole width. */
    private const val SIDE = 2560
    private const val LEAST_FREE = 300_000_000L
    private const val PATIENCE_MS = 30 * 60_000L

    /** Google writes times such as "3.500s". */
    fun millis(duration: String?): Long? = duration?.removeSuffix("s")?.toDoubleOrNull()?.let { (it * 1000).toLong() }
  }
}
