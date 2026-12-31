package com.tv.shelf.player.ui

import com.tv.shelf.player.data.Video
import java.util.Locale

fun formatTime(ms: Long): String {
  val seconds = ms / 1000
  val (h, m, s) = Triple(seconds / 3600, seconds / 60 % 60, seconds % 60)
  return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
}

fun formatSize(bytes: Long): String = when {
  bytes >= 1_000_000_000 -> String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)
  bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
  else -> "${maxOf(bytes / 1000, 1)} KB"
}

fun videoCount(count: Int) = if (count == 1) "1 video" else "$count videos"

val Video.details get() = listOfNotNull(title.quality, formatSize(sizeBytes)).joinToString(" · ")
