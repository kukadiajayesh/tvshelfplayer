package com.tv.shelf.player.ui

import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.MovieInfo
import java.text.DateFormat
import java.util.Date
import java.util.Locale

fun formatTime(ms: Long): String {
  val seconds = ms / 1000
  val (h, m, s) = Triple(seconds / 3600, seconds / 60 % 60, seconds % 60)
  return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
}

/** In whole minutes, like "1 h 10 min". The last one still counts as a minute. */
fun formatMinutes(ms: Long): String {
  val minutes = ((ms + 59_999) / 60_000).coerceAtLeast(1)
  return listOfNotNull("${minutes / 60} h".takeIf { minutes >= 60 }, "${minutes % 60} min".takeIf { minutes % 60 > 0 }).joinToString(" ")
}

fun formatSize(bytes: Long): String = when {
  bytes >= 1_000_000_000_000 -> String.format(Locale.ROOT, "%.1f TB", bytes / 1e12)
  bytes >= 1_000_000_000 -> String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)
  bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
  else -> "${maxOf(bytes / 1000, 1)} KB"
}

/** The day, as people write it where the viewer is. Empty if nobody knows. */
fun formatDate(millis: Long): String = if (millis <= 0) "" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(millis))

fun videoCount(count: Int) = if (count == 1) "1 video" else "$count videos"

val Video.details get() = listOfNotNull(title.quality, formatSize(sizeBytes)).joinToString(", ")

/** Lets a long path go on in the next line after any folder or dot, and not only after a space. */
fun breakable(path: String) = path.replace("\\", "\\\u200B").replace(".", ".\u200B").replace("_", "_\u200B")

private val yearAtEnd = Regex("""\s*\(((?:19|20)\d{2})\)$""")

/** The name and the year apart: "Night Ferry (2023)" becomes "Night Ferry" and "2023". */
fun nameAndYear(video: Video, info: MovieInfo?): Pair<String, String?> {
  if (info != null) return info.title to info.year?.toString()
  val name = video.title.name
  return name.replace(yearAtEnd, "").ifEmpty { name } to yearAtEnd.find(name)?.groupValues?.get(1)
}
