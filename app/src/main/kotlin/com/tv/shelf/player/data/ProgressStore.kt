package com.tv.shelf.player.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class Progress(val positionMs: Long, val durationMs: Long, val updatedAt: Long) {
  val fraction get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
  /** The last stretch is credits, so it counts as watched. */
  val isWatched get() = fraction >= 0.95f
  val isResumable get() = positionMs >= 10_000 && !isWatched
}

/** How far each video has been played, by video id. */
class ProgressStore(context: Context) {
  private val prefs = context.getSharedPreferences("progress", Context.MODE_PRIVATE)
  private val state = MutableStateFlow(
    prefs.all.mapNotNull { (id, value) -> (value as? String)?.let(::decode)?.let { id to it } }.toMap()
  )
  val all: StateFlow<Map<String, Progress>> = state

  operator fun get(id: String) = state.value[id]

  fun save(id: String, positionMs: Long, durationMs: Long) {
    if (durationMs <= 0) return
    val progress = Progress(positionMs, durationMs, System.currentTimeMillis())
    state.update { it + (id to progress) }
    prefs.edit { putString(id, encode(progress)) }
  }

  /** Takes over what the viewer has watched on another device, unless it is newer here. */
  fun adopt(others: Map<String, Progress>) {
    val newer = others.filter { (id, progress) -> progress.updatedAt > (this[id]?.updatedAt ?: 0) }
    state.update { it + newer }
    prefs.edit { newer.forEach { (id, progress) -> putString(id, encode(progress)) } }
  }

  /** Forgets everything that was watched [until] then. */
  fun forget(until: Long) {
    val old = state.value.filterValues { it.updatedAt <= until }.keys
    state.update { it - old }
    prefs.edit { old.forEach(::remove) }
  }

  /** Lets the copy of a video that is about to play continue where the other copy stopped. */
  fun carryOver(fromId: String, toId: String) {
    val from = this[fromId] ?: return
    if (from.updatedAt > (this[toId]?.updatedAt ?: 0)) save(toId, from.positionMs, from.durationMs)
  }

  private fun encode(progress: Progress) = "${progress.positionMs},${progress.durationMs},${progress.updatedAt}"

  private fun decode(value: String): Progress? {
    val parts = value.split(',').map { it.toLongOrNull() ?: return null }
    return if (parts.size == 3) Progress(parts[0], parts[1], parts[2]) else null
  }
}
