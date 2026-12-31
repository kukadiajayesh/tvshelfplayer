package com.tv.shelf.player.movies

import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import org.json.JSONException
import org.json.JSONObject

/** Looks every film and show up once and remembers the answer on the TV. */
class MovieInfoRepository(
  private val prefs: SharedPreferences,
  private val titles: TitleStore,
  private val gemini: Gemini?,
  private val tmdb: Tmdb?,
) {
  private class Saved(val info: MovieInfo?, val at: Long) {
    /** Ratings move slowly; a film TMDB did not know may be added any day. */
    fun isOld(now: Long) = now - at > (if (info != null) 30 else 3) * DAY_MS
  }

  private val saved = prefs.all.mapNotNull { (key, value) -> (value as? String)?.let(::decode)?.let { key to it } }.toMap().toMutableMap()
  // Without TMDB there is nothing to show, not even from before.
  private val state = MutableStateFlow(if (tmdb == null) emptyMap() else saved.mapNotNull { (key, value) -> value.info?.let { key to it } }.toMap())
  /** By [infoKey]. */
  val all: StateFlow<Map<String, MovieInfo>> = state

  /** Finds what is missing among [subjects]. Tries again later if the internet or a service is down. */
  suspend fun lookUp(subjects: List<Subject>) {
    if (tmdb == null) return
    while (true) {
      try {
        val now = System.currentTimeMillis()
        val missing = subjects.filter { saved[it.key]?.isOld(now) != false }
        // All batches, even if one of them is not complete.
        if (missing.chunked(BATCH).map { lookUpBatch(it, tmdb) }.all { it }) return
      } catch (e: IOException) {
        Log.w(TAG, "Looking up films failed: ${e.message}")
        // Asking again does not make a refused key right.
        if (e is HttpError && e.isKeyRefused) return
      }
      delay(RETRY_MS)
    }
  }

  /** False when something is left for later. */
  private suspend fun lookUpBatch(subjects: List<Subject>, tmdb: Tmdb): Boolean {
    var isComplete = true
    val answers = try {
      if (gemini == null) emptyMap() else runInterruptible(Dispatchers.IO) { titles.answers(subjects, gemini::clean) }
    } catch (e: IOException) {
      // Our own reading of the names finds most films too.
      Log.w(TAG, "Cleaning titles failed: ${e.message}")
      isComplete = e is HttpError && e.isKeyRefused
      emptyMap()
    }
    for (subject in subjects) {
      val answer = answers[subject.key]
      val own = CleanTitle(subject.title, subject.year)
      val info = if (answer?.isRejected == true) null else listOfNotNull(answer?.title, own).distinct().firstNotNullOfOrNull { find(it, subject, tmdb) }
      // While Gemini is away a miss may only be a messy name, so that is left for the next time.
      if (info != null || isComplete) save(subject.key, info)
    }
    Log.i(TAG, "Looked up ${subjects.size}, found ${subjects.count { saved[it.key]?.info != null }}")
    return isComplete
  }

  private suspend fun find(title: CleanTitle, subject: Subject, tmdb: Tmdb): MovieInfo? {
    if (title.title.none { it.isLetterOrDigit() }) return null
    return try {
      runInterruptible(Dispatchers.IO) { tmdb.find(title.title, title.year ?: subject.year, subject.isShow) }
    } catch (e: HttpError) {
      // One title TMDB cannot handle must not hold up the rest.
      if (e.isKeyRefused || e.status !in 400..499 || e.status == 429) throw e
      null
    }
  }

  private fun save(key: String, info: MovieInfo?) {
    val value = Saved(info, System.currentTimeMillis())
    saved[key] = value
    prefs.edit { putString(key, encode(value)) }
    state.update { if (info != null) it + (key to info) else it - key }
  }

  private fun encode(value: Saved): String = JSONObject().put("at", value.at).apply {
    value.info?.let {
      put("title", it.title).put("year", it.year).put("description", it.description)
      put("rating", it.rating).put("poster", it.poster).put("backdrop", it.backdrop)
    }
  }.toString()

  private fun decode(value: String): Saved? = try {
    val json = JSONObject(value)
    fun text(name: String) = if (json.has(name)) json.getString(name) else null
    val info = text("title")?.let { title ->
      MovieInfo(title, json.optInt("year").takeIf { it > 0 }, text("description").orEmpty(), json.optDouble("rating").takeIf { it > 0 }, text("poster"), text("backdrop"))
    }
    Saved(info, json.getLong("at"))
  } catch (_: JSONException) {
    null
  }

  private companion object {
    const val TAG = "MovieInfo"
    const val BATCH = 40
    const val RETRY_MS = 10 * 60_000L
    const val DAY_MS = 24 * 60 * 60_000L
  }
}
