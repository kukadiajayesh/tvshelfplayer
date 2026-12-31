package com.tv.shelf.player.torrent

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A torrent on the list. [hash] is what its videos are known by, as soon as that is known. */
data class SavedTorrent(val id: String, val name: String, val link: String?, val hash: String?)

/** Torrents to watch another time. Only what opens them is kept, and nothing is downloaded before that. */
class WatchLater(context: Context, private val scope: CoroutineScope) {
  private val saved = context.getSharedPreferences("watch-later", Context.MODE_PRIVATE)
  private val folder = context.filesDir.resolve("watch-later")
  private val mutableList = MutableStateFlow(decodeSaved(saved.getString(LIST, null).orEmpty()))
  /** The last one that was added first. */
  val list: StateFlow<List<SavedTorrent>> = mutableList

  /** Puts [source] at the top of the list, once. */
  fun add(source: TorrentSource) = scope.launch(Dispatchers.IO) {
    synchronized(this@WatchLater) {
      if (source.file != null) try {
        folder.mkdirs()
        fileOf(source.id).writeBytes(source.file)
      } catch (e: IOException) {
        Log.w("WatchLater", "Not saved", e)
        return@launch
      }
      val before = mutableList.value.firstOrNull { it.id == source.id }
      change { list -> listOf(SavedTorrent(source.id, before?.name ?: source.name, source.link, before?.hash)) + list.filter { it.id != source.id } }
    }
  }

  fun remove(id: String) = scope.launch(Dispatchers.IO) {
    synchronized(this@WatchLater) {
      change { list -> list.filter { it.id != id } }
      fileOf(id).delete()
    }
  }

  /** What is in a torrent is only known once it has been opened: its real [name] for example. */
  fun learned(id: String, name: String, hash: String) = scope.launch(Dispatchers.IO) {
    synchronized(this@WatchLater) { if (mutableList.value.any { it.id == id }) change { list -> list.map { if (it.id == id) it.copy(name = name, hash = hash) else it } } }
  }

  /** Null if its file is gone. Blocks. */
  fun sourceOf(torrent: SavedTorrent): TorrentSource? {
    if (torrent.link != null) return TorrentSource.ofLink(torrent.link)
    return try {
      TorrentSource.ofFile(torrent.name, fileOf(torrent.id).readBytes())
    } catch (e: IOException) {
      null
    }
  }

  private fun fileOf(id: String) = File(folder, "$id.torrent")

  private fun change(change: (List<SavedTorrent>) -> List<SavedTorrent>) {
    val list = change(mutableList.value)
    saved.edit { putString(LIST, encodeSaved(list)) }
    mutableList.value = list
  }

  private companion object { const val LIST = "list" }
}

internal fun encodeSaved(list: List<SavedTorrent>): String =
  JSONArray(list.map { JSONObject().put("id", it.id).put("name", it.name).putOpt("link", it.link).putOpt("hash", it.hash) }).toString()

internal fun decodeSaved(text: String): List<SavedTorrent> = try {
  val all = JSONArray(text.ifEmpty { "[]" })
  (0 until all.length()).map { all.getJSONObject(it) }.map {
    SavedTorrent(it.getString("id"), it.getString("name"), it.optString("link").ifEmpty { null }, it.optString("hash").ifEmpty { null })
  }
} catch (e: JSONException) {
  emptyList()
}
