package com.tv.shelf.player.edit

import kotlin.math.pow

/** How a video is stored. */
enum class Coding(val label: String, val mime: String) { H264("H.264", "video/avc"), H265("H.265", "video/hevc") }

/** How large its picture may be. Null leaves it as it is. */
enum class PictureSize(val label: String, val height: Int?) { Same("As it is", null), P1080("1080p", 1080), P720("720p", 720), P480("480p", 480) }

/** What to do with a video. */
sealed interface Edit {
  class Convert(val coding: Coding, val size: PictureSize) : Edit
  data object Sound : Edit
  /** Each of [parts] becomes a video of its own, from a place to another in milliseconds. */
  class Split(val parts: List<LongRange>) : Edit
  /** [strength] from 0 to 1 is for the picture. */
  class Clean(val picture: Boolean, val sound: Boolean, val strength: Float) : Edit
}

/** What can be known about a video without playing it. The codings are the names that Android has for them. */
data class Facts(val durationMs: Long, val video: String?, val width: Int, val height: Int, val framesPerSecond: Float, val sound: String?, val channels: Int, val isHdr: Boolean, val bitsPerSecond: Long) {
  /** Whether the picture has to be made anew for that. Otherwise it is only wrapped differently, which is quick and loses nothing. */
  fun needsNewPicture(edit: Edit.Convert) = video != edit.coding.mime || edit.size.height.let { it != null && height > it }
}

/** How much more a coding gets out of the same room than H.264 does. */
private fun worth(mime: String?) = when (mime) {
  "video/hevc", "video/x-vnd.on2.vp9", "video/dolby-vision" -> 1.5
  "video/av01" -> 1.8
  "video/mp4v-es", "video/mpeg2", "video/3gpp" -> 0.6
  else -> 1.0
}

/**
 * How many bits a second of the new picture gets: plenty for what the encoders in phones and TVs make of them, but hardly
 * more than the old one needed. A small picture needs more for each of its points than a large one.
 */
fun bitrateFor(coding: Coding, width: Int, height: Int, facts: Facts): Int {
  val frames = if (facts.framesPerSecond in 1f..120f) facts.framesPerSecond else 25f
  val points = width.toDouble() * height
  val usual = points * frames * 0.13 * (1920 * 1080 / points.coerceAtLeast(1.0)).pow(0.25) / worth(coding.mime)
  // Something is lost each time, so it gets a little more than would be the same.
  val old = facts.bitsPerSecond * 1.25 * worth(facts.video) / worth(coding.mime)
  return minOf(usual, if (old > 0) old else usual).coerceAtLeast(400_000.0).toInt()
}

/** "1:05:00", "12:30" or "45" in milliseconds, or null if it is no time. */
fun parseTime(text: String): Long? {
  val parts = text.trim().split(':')
  if (parts.size > 3 || parts.any { it.isEmpty() || it.length > 5 || !it.all { c -> c in '0'..'9' } }) return null
  // Only the first may have more than 59.
  if (parts.drop(1).any { it.length != 2 || it.toInt() > 59 }) return null
  return parts.fold(0L) { sum, it -> sum * 60 + it.toLong() } * 1000
}

/** [count] parts of the same length. */
fun equalParts(durationMs: Long, count: Int): List<LongRange> = (0 until count).map { durationMs * it / count..durationMs * (it + 1) / count }

/** The parts between the times in [text], such as "12:30, 1:05:00". Throws with what is wrong with them. */
fun partsAt(text: String, durationMs: Long): List<LongRange> {
  val times = text.split(',', ';', ' ').filter { it.isNotBlank() }.map { parseTime(it) ?: throw IllegalArgumentException("“${it.trim()}” is not a time. Write it like 12:30 or 1:05:00.") }
  require(times.isNotEmpty()) { "Type where to cut, like 12:30, 1:05:00." }
  times.firstOrNull { it <= 0 || it >= durationMs }?.let { throw IllegalArgumentException("The video is not that long, or does not begin before that.") }
  return (listOf(0L) + times.distinct().sorted() + durationMs).zipWithNext { a, b -> a..b }
}

/** The piece between two times. Without the first it begins at the beginning, and without the second it goes on to the end. */
fun pieceOf(from: String, to: String, durationMs: Long): LongRange {
  fun time(text: String, otherwise: Long) = if (text.isBlank()) otherwise else parseTime(text) ?: throw IllegalArgumentException("“${text.trim()}” is not a time. Write it like 12:30 or 1:05:00.")
  val piece = time(from, 0)..minOf(time(to, durationMs), durationMs)
  require(piece.first < piece.last) { "The end has to come after the beginning." }
  require(piece.first > 0 || piece.last < durationMs) { "Type where the piece begins or ends." }
  return piece
}
