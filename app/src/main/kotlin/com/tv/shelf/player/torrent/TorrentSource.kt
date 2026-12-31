package com.tv.shelf.player.torrent

import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.Subtitle
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.smb.DownloadsScanner
import java.net.URLDecoder
import java.security.MessageDigest

/** What stands for the share of a video in a torrent. No PC has this id. */
const val TORRENT_SHARE = "torrent:files"

val Video.isTorrent get() = share == TORRENT_SHARE

/** Something to open: a link, or what is in a `.torrent` file. */
class TorrentSource private constructor(val name: String, val link: String?, val file: ByteArray?) {
  /** The same for the same torrent file or link, whatever trackers the link names. Fit for the name of a file. */
  val id: String by lazy {
    val code = link?.let { codeInLink.find(it) }?.groupValues?.get(1)?.lowercase()
    code ?: MessageDigest.getInstance("SHA-1").digest(file ?: link!!.toByteArray()).joinToString("") { "%02x".format(it) }
  }

  companion object {
    /** No torrent file is larger. Whatever is came here by mistake. */
    const val MAX_FILE = 10 * 1024 * 1024

    fun ofFile(name: String, bytes: ByteArray) = TorrentSource(name.removeSuffix(".torrent"), null, bytes)

    /** Null if [text] is no link to a torrent: a magnet link, the address of a torrent file, or only the code of one. */
    fun ofLink(text: String): TorrentSource? {
      val link = text.trim()
      if (hash.matches(link)) return TorrentSource(nameless(link), "magnet:?xt=urn:btih:$link", null)
      if (link.startsWith("https://", ignoreCase = true) && link.substringBefore('?').substringBefore('#').endsWith(".torrent", ignoreCase = true)) {
        return TorrentSource(decoded(link.substringBefore('?').substringAfterLast('/')).removeSuffix(".torrent"), link, null)
      }
      if (!link.startsWith("magnet:?", ignoreCase = true) || !link.contains("xt=urn:bt", ignoreCase = true) || link.any { it.isWhitespace() }) return null
      val name = link.substringAfter('?').split('&').firstOrNull { it.startsWith("dn=", ignoreCase = true) }?.substring(3)
      return TorrentSource(name?.let(::decoded)?.takeIf { it.isNotBlank() } ?: nameless(codeInLink.find(link)?.groupValues?.get(1).orEmpty()), link, null)
    }

    /** To tell several apart whose names are not known yet. */
    private fun nameless(code: String) = "Torrent ${code.take(6).lowercase()}".trim()
    private val codeInLink = Regex("""xt=urn:bt[im]h:([0-9a-zA-Z]+)""", RegexOption.IGNORE_CASE)
    private val hash = Regex("[0-9a-fA-F]{40}|[2-7a-zA-Z]{32}")
    private fun decoded(text: String) = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
  }
}

/** One file of a torrent. [path] has slashes, as in the torrent. */
data class TorrentFile(val index: Int, val path: String, val sizeBytes: Long) {
  val name get() = path.substringAfterLast('/')
  val folder get() = path.substringBeforeLast('/', "")
}

/** The videos among [files], as the player knows them, with the subtitles that are named after them. */
fun videosOf(hash: String, files: List<TorrentFile>): List<Video> {
  fun extension(file: TorrentFile) = file.name.substringAfterLast('.', "").lowercase()
  fun address(file: TorrentFile) = "$hash\\${file.index}\\${file.name}"
  val videos = files.filter { extension(it) in DownloadsScanner.VIDEO_EXTENSIONS && !DownloadsScanner.isSample(it.name) && !DownloadsScanner.isCode(it.name, it.sizeBytes) }
  val subtitles = files.filter { extension(it) in DownloadsScanner.SUBTITLE_EXTENSIONS }
  return videos.map { video ->
    Video(
      TORRENT_SHARE, address(video), VideoTitle.parse(video.name), video.sizeBytes, 0,
      subtitles.filter { DownloadsScanner.ownsSubtitle(video.name, it.name, isOnlyVideo = videos.size == 1) }.map { Subtitle(address(it), DownloadsScanner.subtitleLabel(it.name, video.name)) },
    )
  }
}

/** The place of a file in its torrent, from the path of a [Video] or [Subtitle]. */
internal fun fileIndexOf(path: String): Int = path.split('\\').getOrNull(1)?.toIntOrNull() ?: -1

/** What there is on the PCs, and the names of those that did not answer. */
class FoundTorrents(val files: List<FoundTorrent>, val silent: List<String>)

/** A `.torrent` file in the Downloads folder of a PC. */
class FoundTorrent(val name: String, val share: String, val path: String, val modifiedMillis: Long) {
  val drive get() = PcShare.name(share)
}
