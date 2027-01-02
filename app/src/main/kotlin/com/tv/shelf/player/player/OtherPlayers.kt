package com.tv.shelf.player.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.activity.result.ActivityResult
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.hierynomus.smbj.share.File
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.ProgressStore
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.gdrive.GoogleDrive
import com.tv.shelf.player.torrent.Torrents
import com.tv.shelf.player.ui.isTv
import com.tv.shelf.player.data.changes
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Another app that can play videos. The [note] is for the viewer, about what it cannot do. */
data class OtherPlayer(val packageName: String, val activity: String, val label: String, val note: String = "")

/** Lets apps such as VLC and MX Player play the videos, and learns from them how far the viewer got. */
@OptIn(UnstableApi::class)
class OtherPlayers(private val context: Context, openFile: (share: String, path: String) -> File, drive: GoogleDrive, torrents: Torrents) {
  private val prefs = context.getSharedPreferences("player", Context.MODE_PRIVATE)
  private val sources = VideoDataSource.Factory(openFile, drive, torrents)
  val streams = StreamServer { file, position -> SourceFile(sources.createDataSource(), file, position) }

  /** The package of the player for everything, or null for the built-in one. It may have been removed since. */
  var preferred: String?
    get() = prefs.getString(PREFERRED, null)
    set(value) = prefs.edit { putString(PREFERRED, value) }

  /** The same whenever it changes, also from another device of the viewer. */
  val preference: Flow<String?> = prefs.changes().map { preferred }

  /** How often the viewer picked each player for a single video, by package. */
  private val picks = context.getSharedPreferences("player-picks", Context.MODE_PRIVATE)
  /** Null for the built-in one. */
  fun picked(player: OtherPlayer?) = keyOf(player).let { picks.edit { putInt(it, picks.getInt(it, 0) + 1) } }
  /** The built-in player and [players], those first that were picked most. Without any picks that is the [usual] one. */
  fun byPicks(players: List<OtherPlayer>, usual: OtherPlayer?): List<OtherPlayer?> = inOrder(players, usual, picks.all.mapValues { it.value as? Int ?: 0 })

  /** How many at the start of [order] make up the group of those picked most. */
  fun pickedOften(order: List<OtherPlayer?>) = often(order, picks.all.mapValues { it.value as? Int ?: 0 })

  private class Playing(val address: Uri, val videoId: String) { val since = SystemClock.elapsedRealtime() }
  private val playing = ArrayDeque<Playing>()

  fun installed(): List<OtherPlayer> {
    val packages = context.packageManager
    // Without a category: with one, Android takes this for a web link and leaves out all but browsers and its own apps.
    val example = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("http://127.0.0.1/film.mkv"), ANY_VIDEO)
    return packages.queryIntentActivities(example, 0)
      // Below zero is Android's own stand-in, which only says that there is no player.
      .filter { it.priority >= 0 && it.activityInfo.packageName != context.packageName && it.activityInfo.exported }
      .distinctBy { it.activityInfo.packageName }
      .map {
        val name = it.activityInfo.packageName
        val note = if (name == VLC && context.isTv) "Starts where you stopped in TvShelfPlayer, but what you watch in VLC isn't remembered." else ""
        OtherPlayer(name, it.activityInfo.name, it.activityInfo.applicationInfo.loadLabel(packages).toString(), note)
      }
      .sortedBy { it.label.lowercase() }
  }

  /** Makes [video] available to [player] and returns what opens it there. To be started for its result, see [closed]. */
  fun open(player: OtherPlayer, video: Video, title: String, resumeAtMs: Long?): Intent {
    val files = listOf(video.path) + video.subtitles.map { it.path }
    val addresses = streams.offer(files.map { SharedFile(it.substringAfterLast('\\'), mimeType(it), VideoDataSource.uri(video, it).toString()) }).map(Uri::parse)
    playing += Playing(addresses.first(), video.id)
    if (playing.size > 5) playing.removeFirst()
    context.startService(Intent(context, StreamService::class.java))
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(addresses.first(), ANY_VIDEO).putExtra("title", title)
    if (player.packageName == VLC) {
      // Its usual entrance does not tell afterwards how far the viewer got.
      // It takes subtitle files only from the device's own storage, so it has to do without them.
      intent.setClassName(VLC, "org.videolan.vlc.gui.video.VideoPlayerActivity")
        .putExtra("from_start", resumeAtMs == null)
        .putExtra("position", resumeAtMs ?: 0L)
      // On a TV it opens its player once more, in its own task. Unless it is there already, that makes two, and the first
      // one stops the video when it closes. The price is that there is no result from another task.
      if (context.isTv) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
      return intent
    }
    // What MX Player understands, and several others after its example.
    intent.setClassName(player.packageName, player.activity).putExtra("return_result", true)
    if (resumeAtMs != null) intent.putExtra("position", resumeAtMs.toInt())
    if (video.subtitles.isNotEmpty()) {
      intent.putExtra("subs", addresses.drop(1).toTypedArray()).putExtra("subs.name", video.subtitles.map { it.label }.toTypedArray())
    }
    return intent
  }

  /** Takes what a player returned when it was closed, and keeps in [progress] how far the viewer got. */
  fun closed(result: ActivityResult, progress: ProgressStore) {
    @Suppress("DEPRECATION")
    fun extra(name: String): Any? = result.data?.extras?.get(name)
    // The one from before may close only after the next has started, for example when it was in a small window.
    val address = result.data?.data ?: (extra("extra_uri") as? String)?.let(Uri::parse)
    val video = (if (address == null) playing.lastOrNull() else playing.lastOrNull { it.address.pathSegments.first() == address.pathSegments.firstOrNull() }) ?: return
    watched(progress[video.videoId], result.resultCode == Activity.RESULT_OK, SystemClock.elapsedRealtime() - video.since, ::extra)
      ?.let { (position, duration) -> progress.save(video.videoId, position, duration) }
  }

  /** Nothing goes to other players any more. */
  fun stop() {
    streams.close()
    context.stopService(Intent(context, StreamService::class.java))
  }

  private class SourceFile(private val source: VideoDataSource, file: SharedFile, position: Long) : OpenFile {
    override val length: Long = try {
      source.open(DataSpec(Uri.parse(file.address), position, C.LENGTH_UNSET.toLong())).also { if (it < 0) throw IOException("Unknown length") }
    } catch (e: IOException) {
      runCatching { source.close() }
      throw if (DataSourceException.isCausedByPositionOutOfRange(e)) PositionOutOfRange() else e
    }

    override fun read(buffer: ByteArray) = source.read(buffer, 0, buffer.size)
    override fun close() { runCatching { source.close() } }
  }

  companion object {
    private const val PREFERRED = "preferred"
    private const val ANY_VIDEO = "video/*"
    private const val LOADED_BY_NOW_MS = 2 * 60_000L
    private const val VLC = "org.videolan.vlc"
    /** No package can be called that. */
    private const val BUILT_IN = "built-in"
    private fun keyOf(player: OtherPlayer?) = player?.packageName ?: BUILT_IN

    /** With the same number of [picks] the [usual] one comes first, then the built-in one, and the others as they are. */
    fun inOrder(players: List<OtherPlayer>, usual: OtherPlayer?, picks: Map<String, Int>): List<OtherPlayer?> = (listOf(usual, null) + players).distinct().sortedByDescending { picks[keyOf(it)] ?: 0 }

    /** At most [OFTEN], and none if there would be nothing left for the other group. */
    fun often(order: List<OtherPlayer?>, picks: Map<String, Int>) = order.count { (picks[keyOf(it)] ?: 0) > 0 }.coerceAtMost(OFTEN).takeIf { it < order.size } ?: 0
    private const val OFTEN = 3

    /** Position and duration that a player reported with [extra] after being open for [openMs], or null if it did not say anything useful. */
    fun watched(before: Progress?, isOk: Boolean, openMs: Long, extra: (String) -> Any?): Pair<Long, Long>? {
      fun time(vararg names: String) = names.firstNotNullOfOrNull { (extra(it) as? Number)?.toLong()?.takeIf { time -> time > 0 } }
      val duration = time("duration", "extra_duration") ?: before?.durationMs
      // At the end VLC has forgotten everything and reports zero, as it does when it is closed while still loading.
      val isVlcAtEnd = isOk && (extra("extra_position") as? Number)?.toLong() == 0L && openMs > LOADED_BY_NOW_MS
      if (extra("end_by") == "playback_completion" || isVlcAtEnd) return (duration ?: 1).let { it to it }
      val position = time("position", "extra_position") ?: return null
      return if (duration == null) null else minOf(position, duration) to duration
    }

    fun mimeType(path: String) = when (path.substringAfterLast('.', "").lowercase()) {
      "mkv" -> "video/x-matroska"
      "mp4", "m4v" -> "video/mp4"
      "webm" -> "video/webm"
      "avi" -> "video/x-msvideo"
      "mov" -> "video/quicktime"
      "ts", "m2ts", "mts" -> "video/mp2t"
      "mpg", "mpeg", "vob" -> "video/mpeg"
      "flv" -> "video/x-flv"
      "wmv" -> "video/x-ms-wmv"
      "3gp" -> "video/3gpp"
      "ogv" -> "video/ogg"
      "srt" -> "application/x-subrip"
      "vtt" -> "text/vtt"
      "ass", "ssa" -> "text/x-ssa"
      else -> "application/octet-stream"
    }
  }
}
