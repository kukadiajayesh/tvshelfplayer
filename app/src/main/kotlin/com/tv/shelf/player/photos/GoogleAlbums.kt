package com.tv.shelf.player.photos

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.tv.shelf.player.gdrive.GoogleAccess
import com.tv.shelf.player.gdrive.HttpError
import com.tv.shelf.player.gdrive.SignInNeeded
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** How it is going with the albums that the viewer chooses in Google Photos. */
sealed interface Linking {
  /** Nothing is going on. [news] is how the last time went. */
  data class Idle(val news: String? = null, val isProblem: Boolean = false) : Linking
  data object Starting : Linking
  data class SignedOut(val prompt: PendingIntent) : Linking
  /** The viewer chooses albums at [address], here or on another device. [hasSome] if there were some before. */
  data class Waiting(val address: String, val hasSome: Boolean) : Linking
  data object Listing : Linking
}

/**
 * Whole albums from Google Photos. For Google this device is a picture frame: the viewer chooses in Google Photos what it may
 * show, and can change that there at any time. Only the list is kept here. The photos come from Google when they are looked at.
 */
class GoogleAlbums(context: Context, private val file: File, private val scope: CoroutineScope) {
  private val google = GoogleAccess(context, PERMISSION, "Google Photos Ambient")
  private val saved = context.getSharedPreferences("google-albums", Context.MODE_PRIVATE)
  private val mutableState = MutableStateFlow<Linking>(Linking.Idle())
  val state: StateFlow<Linking> = mutableState
  private val mutableAlbums = MutableStateFlow(emptyList<Album>())
  val albums: StateFlow<List<Album>> = mutableAlbums
  private val mutableLinked = MutableStateFlow(saved.contains(DEVICE))
  /** Whether Google knows this device, also when no album has been chosen. */
  val isLinked: StateFlow<Boolean> = mutableLinked

  private class Address(val url: String) { val since = SystemClock.elapsedRealtime() }
  /** Where the photos are, by their id. Google lets such an address work for an hour. */
  private val addresses = ConcurrentHashMap<String, Address>()
  private val asking = Mutex()
  private var work: Job? = null
  private val opening = scope.launch(Dispatchers.IO) { mutableAlbums.value = runCatching { decodeAlbums(file.readText()) }.getOrDefault(emptyList()) }

  fun signInProblem(data: Intent?) = google.signInProblem(data)

  /** Shows the viewer where to choose albums, waits until that is done, and lists what is in them. */
  fun choose() = start(Linking.Starting) {
    val device = device() ?: create()
    val before = device.sources
    mutableState.value = Linking.Waiting(device.address, hasSome = device.isSet)
    val began = SystemClock.elapsedRealtime()
    var now = device
    // With some already chosen, only a change can tell. The viewer may also say so, see [finish].
    while (!now.isSet || now.sources == before && device.isSet) {
      if (SystemClock.elapsedRealtime() - began > PATIENCE_MS) return@start Linking.Idle(if (now.isSet) null else "Nothing was chosen in time. Try again when you are ready.", isProblem = !now.isSet)
      // Each time counts among the few that Google allows in a day.
      delay(now.pollMs.coerceIn(5_000, 60_000))
      now = try {
        device() ?: throw IOException("Gone")
      } catch (e: HttpError) {
        if (e.status == 429 || e.status >= 500) now else throw e
      }
    }
    list(now)
  }

  /** The viewer has chosen, or changed nothing. */
  fun finish() = start(Linking.Listing) { device()?.let { list(it) } ?: Linking.Idle() }

  /** Looks for new photos in the albums, if the last time is long ago. Says nothing if it does not work. */
  fun refreshIfStale(isAsked: Boolean = false) {
    if (!mutableLinked.value || work?.isActive == true) return
    val age = System.currentTimeMillis() - saved.getLong(LISTED, 0)
    if (age in 0..(if (isAsked) SOON_MS else STALE_MS)) return
    work = scope.launch {
      opening.join()
      try {
        device()?.let { list(it) }
      } catch (e: IOException) {
        ensureActive()
        Log.w("GoogleAlbums", "Not refreshed", e)
      } catch (e: JSONException) {
        Log.w("GoogleAlbums", "Not refreshed", e)
      }
    }
  }

  /** For when the viewer leaves. What is being listed is still finished. */
  fun leave() {
    if (mutableState.value == Linking.Listing) return
    val before = work
    mutableState.value = Linking.Idle()
    work = scope.launch {
      before?.cancelAndJoin()
      mutableState.value = Linking.Idle()
    }
  }

  /** Takes this device out of Google Photos, and the albums out of the app. Nothing happens to the photos. */
  fun disconnect() = start(Linking.Starting) {
    val id = saved.getString(DEVICE, null)
    try {
      if (id != null) ask("devices/${Uri.encode(id)}", "DELETE")
    } catch (e: HttpError) {
      // It is gone already, or belongs to an account that is not signed in any more.
      if (e.status != 404 && e.status != 403) throw e
    }
    forget()
    Linking.Idle()
  }

  private fun start(first: Linking, action: suspend () -> Linking): Unit {
    val before = work
    mutableState.value = first
    work = scope.launch {
      before?.cancelAndJoin()
      opening.join()
      mutableState.value = first
      mutableState.value = try {
        action()
      } catch (e: SignInNeeded) {
        ensureActive()
        Linking.SignedOut(e.prompt)
      } catch (e: IOException) {
        ensureActive()
        Log.w("GoogleAlbums", "Failed", e)
        Linking.Idle(explain(e), isProblem = true)
      } catch (e: JSONException) {
        ensureActive()
        Linking.Idle("Google Photos sent an answer this app does not understand.", isProblem = true)
      }
    }
  }

  private fun explain(e: IOException) = when {
    e is HttpError && e.status == 429 -> "Google Photos has answered as often as it may today. Try again tomorrow."
    e is HttpError && "FAILED_PRECONDITION" in e.body -> "No albums are chosen in Google Photos yet."
    else -> google.explain(e)
  }

  /** Null if there is none yet, or Google does not know it any more. */
  private suspend fun device(): AmbientDevice? {
    val id = saved.getString(DEVICE, null) ?: return null
    return try {
      decodeDevice(ask("devices/${Uri.encode(id)}"))
    } catch (e: HttpError) {
      // Taken out in Google Photos, or another account has signed in since.
      if (e.status != 404) throw e
      forget()
      null
    }
  }

  private suspend fun create(): AmbientDevice {
    // Written down first: without the answer, this is the only way to find the device again.
    val request = saved.getString(REQUEST, null) ?: UUID.randomUUID().toString().also { saved.edit().putString(REQUEST, it).commit() }
    suspend fun attempt() = decodeDevice(ask("devices?requestId=$request", "POST", JSONObject().put("displayName", "TvShelfPlayer on ${Build.MODEL}".take(100)).toString()))
    val device = try {
      attempt()
    } catch (e: HttpError) {
      if (e.status != 409) throw e
      ask("devices/$request", "DELETE")
      attempt()
    }
    saved.edit().putString(DEVICE, device.id).apply()
    mutableLinked.value = true
    return device
  }

  private fun forget() {
    saved.edit().clear().apply()
    addresses.clear()
    file.delete()
    mutableAlbums.value = emptyList()
    mutableLinked.value = false
  }

  private suspend fun list(device: AmbientDevice): Linking {
    mutableState.value.let { if (it is Linking.Waiting || it == Linking.Starting) mutableState.value = Linking.Listing }
    var room = MOST
    val albums = device.sources.mapNotNull { source ->
      val photos = asking.withLock { photosOf(device.id, source.id, room) }
      room -= photos.size
      if (photos.isEmpty()) null else Album(LINKED_SHARE, source.id, source.name, photos)
    }
    keep(albums)
    saved.edit().putLong(LISTED, System.currentTimeMillis()).apply()
    return Linking.Idle(if (albums.isEmpty() && device.isSet) "Google found no photos for this device in what you chose. It leaves out screenshots, documents and blurred photos." else null)
  }

  /** The newest first. Also learns where they are. */
  private suspend fun photosOf(device: String, source: String, most: Int): List<Photo> {
    val photos = LinkedHashMap<String, Photo>()
    var page = ""
    while (photos.size < most) {
      // Google does not tell what its own choice consists of. Without a source it gives some of everything.
      val from = if (source == HIGHLIGHTS) "" else "&mediaSourceId=${Uri.encode(source)}"
      val answer = ask("mediaItems?deviceId=${Uri.encode(device)}&pageSize=100$from${if (page.isEmpty()) "" else "&pageToken=${Uri.encode(page)}"}")
      val before = photos.size
      decodeItems(source, answer).forEach { (photo, url) ->
        photos[photo.path] = photo
        addresses[photo.path] = Address(url)
      }
      page = answer.optString("nextPageToken")
      // After the last page Google may start over with the first.
      if (page.isEmpty() || photos.size == before || source == HIGHLIGHTS) break
    }
    return photos.values.take(most).sortedByDescending { it.modifiedMillis }
  }

  /** The bytes of a photo that fits into a square of [side] pixels. */
  suspend fun read(photo: Photo, side: Int): ByteArray {
    val known = address(photo, null)
    return try {
      fetch(known, side)
    } catch (e: HttpError) {
      // It did not work for as long as it should have.
      if (e.status != 403 && e.status != 404) throw e
      fetch(address(photo, known), side)
    }
  }

  private suspend fun fetch(address: Address, side: Int): ByteArray {
    val uri = Uri.parse(address.url)
    // The token must never go to anyone but Google.
    if (uri.scheme != "https" || uri.host?.endsWith(".googleusercontent.com") != true) throw IOException("Not an address of Google")
    return runInterruptible(Dispatchers.IO) { google.fetch("${address.url}=w$side-h$side") }
  }

  /** Where [photo] is now, but not [broken]. Many photos may ask at once, and one answer is for all of an album. */
  private suspend fun address(photo: Photo, broken: Address?): Address {
    fun known() = addresses[photo.path]?.takeIf { it !== broken && SystemClock.elapsedRealtime() - it.since < ADDRESS_MS }
    return known() ?: asking.withLock {
      known() ?: run {
        val device = saved.getString(DEVICE, null) ?: throw IOException("No albums")
        try {
          photosOf(device, photo.path.substringBefore('\\'), MOST)
        } catch (e: JSONException) {
          throw IOException(e)
        }
        known() ?: throw IOException("Not in the album any more")
      }
    }
  }

  private suspend fun ask(what: String, method: String = "GET", json: String? = null): JSONObject =
    runInterruptible(Dispatchers.IO) { JSONObject(google.fetch("$API/$what", method, json).decodeToString().ifBlank { "{}" }) }

  private suspend fun keep(albums: List<Album>) {
    runInterruptible(Dispatchers.IO) {
      val partial = File(file.path + ".part")
      partial.writeText(encodeAlbums(albums))
      if (!partial.renameTo(file)) throw IOException("Could not keep the list of albums")
    }
    mutableAlbums.value = albums
  }

  internal companion object {
    private const val API = "https://photosambient.googleapis.com/v1"
    const val PERMISSION = "https://www.googleapis.com/auth/photosambient.mediaitems"
    private const val DEVICE = "device"
    private const val REQUEST = "request"
    private const val LISTED = "listed"
    private const val HIGHLIGHTS = "highlights"
    /** Of all albums together. Google answers 240 times a day, with up to 100 photos each time. */
    private const val MOST = 4_000
    private const val STALE_MS = 12 * 3_600_000L
    private const val SOON_MS = 10 * 60_000L
    private const val ADDRESS_MS = 55 * 60_000L
    private const val PATIENCE_MS = 15 * 60_000L
  }
}

internal class AmbientDevice(val id: String, val address: String, val isSet: Boolean, val sources: List<Source>, val pollMs: Long) {
  data class Source(val id: String, val name: String)
}

internal fun decodeDevice(answer: JSONObject) = AmbientDevice(
  answer.getString("id"), answer.optString("settingsUri"), answer.optBoolean("mediaSourcesSet"),
  answer.optJSONArray("mediaSources").objects().map { AmbientDevice.Source(it.getString("id"), it.optString("displayName").ifEmpty { "Google Photos" }) },
  GooglePhotos.millis(answer.optJSONObject("pollingConfig")?.optString("pollInterval")) ?: 10_000,
)

/** The photos in one answer, each with its address. Videos are left out. */
internal fun decodeItems(source: String, answer: JSONObject): List<Pair<Photo, String>> = answer.optJSONArray("mediaItems").objects().mapNotNull { item ->
  val file = item.optJSONObject("mediaFile") ?: return@mapNotNull null
  val url = file.optString("baseUrl")
  if (url.isEmpty() || !file.optString("mimeType", "image/").startsWith("image/")) return@mapNotNull null
  val size = file.optJSONObject("mediaFileMetadata")
  val width = size?.optInt("width") ?: 0
  val height = size?.optInt("height") ?: 0
  val taken = runCatching { Instant.parse(item.getString("createTime")).toEpochMilli() }.getOrDefault(0)
  // Google gives them no name here.
  Photo(LINKED_SHARE, "$source\\${item.getString("id")}", 0, taken, "Photo", if (width > 0 && height > 0) width.toFloat() / height else null) to url
}

internal fun encodeAlbums(albums: List<Album>): String = JSONArray(albums.map { album ->
  JSONObject().put("id", album.path).put("name", album.name).put(
    "photos", JSONArray(album.photos.map { JSONObject().put("id", it.path.substringAfter('\\')).put("taken", it.modifiedMillis).putOpt("shape", it.shape?.toDouble()) }),
  )
}).toString()

internal fun decodeAlbums(text: String): List<Album> = JSONArray(text).objects().map { album ->
  val id = album.getString("id")
  Album(LINKED_SHARE, id, album.getString("name"), album.getJSONArray("photos").objects().map {
    Photo(LINKED_SHARE, "$id\\${it.getString("id")}", 0, it.getLong("taken"), "Photo", it.optDouble("shape").takeIf { shape -> shape > 0 }?.toFloat())
  })
}

private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else List(length()) { getJSONObject(it) }
