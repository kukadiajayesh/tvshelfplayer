package com.tv.shelf.player

import com.tv.shelf.player.torrent.Pieces
import com.tv.shelf.player.torrent.SavedTorrent
import com.tv.shelf.player.torrent.TorrentFile
import com.tv.shelf.player.torrent.TorrentSource
import com.tv.shelf.player.torrent.decodeSaved
import com.tv.shelf.player.torrent.encodeSaved
import com.tv.shelf.player.torrent.fileIndexOf
import com.tv.shelf.player.torrent.isTorrent
import com.tv.shelf.player.torrent.videosOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentTest {
  private val hash = "08ada5a7a6183aae1e09d831df6748d566095a10"

  @Test fun knowsLinks() {
    assertEquals("Sintel (2010)", TorrentSource.ofLink(" magnet:?xt=urn:btih:$hash&dn=Sintel+%282010%29&tr=udp%3A%2F%2Fa ")?.name)
    assertEquals("Torrent 08ada5", TorrentSource.ofLink("magnet:?xt=urn:btih:$hash")?.name)
    assertEquals("magnet:?xt=urn:btih:$hash", TorrentSource.ofLink(hash)?.link)
    assertEquals("big buck", TorrentSource.ofLink("https://example.org/a/big%20buck.torrent?x=1")?.name)
    listOf("", "magnet:?dn=x", "http://example.org/a.torrent", "https://example.org/a.html", "file:///sdcard/a.torrent", "magnet:?xt=urn:btih:$hash two words", "Sintel").forEach { assertNull(it, TorrentSource.ofLink(it)) }
  }

  @Test fun recognisesTheSameTorrent() {
    val id = TorrentSource.ofLink("magnet:?xt=urn:btih:$hash&dn=Sintel")!!.id
    assertEquals(hash, id)
    // Another name and other trackers, or only the code.
    assertEquals(id, TorrentSource.ofLink("magnet:?dn=x&tr=udp%3A%2F%2Fa&xt=urn:btih:${hash.uppercase()}")?.id)
    assertEquals(id, TorrentSource.ofLink(hash)?.id)
    // Everything else becomes something that can be the name of a file.
    listOf(TorrentSource.ofLink("https://example.org/../a.torrent")!!, TorrentSource.ofFile("a.torrent", byteArrayOf(1, 2))).forEach { assertTrue(it.id, it.id.matches(Regex("[0-9a-f]{40}"))) }
  }

  @Test fun keepsTheListToWatch() {
    val list = listOf(SavedTorrent("a", "Sintel “2010”", "magnet:?xt=urn:btih:$hash&dn=x", hash, 9), SavedTorrent("b", "From a file", null, null, 5))
    assertEquals(list, decodeSaved(encodeSaved(list)))
    // From before the time was kept.
    assertEquals(listOf(2L, 1L), decodeSaved("""[{"id":"a","name":"A"},{"id":"b","name":"B"}]""").map { it.addedAt })
    assertEquals(emptyList<SavedTorrent>(), decodeSaved(""))
    assertEquals(emptyList<SavedTorrent>(), decodeSaved("{broken"))
  }

  @Test fun findsVideosWithTheirSubtitles() {
    val files = listOf("Show/Show.S01E01.mkv", "Show/Show.S01E01.en.srt", "Show/Show.S01E02.mkv", "Show/readme.txt", "Show/Sample/show-sample.mkv").mapIndexed { i, path -> TorrentFile(i, path, 100) }
    val videos = videosOf(hash, files)
    assertEquals(listOf(0, 2), videos.map { fileIndexOf(it.path) })
    assertEquals(listOf(listOf(1), emptyList()), videos.map { v -> v.subtitles.map { fileIndexOf(it.path) } })
    assertTrue(videos.all { it.isTorrent })
    assertEquals(2, videos.map { it.id }.toSet().size)
    assertEquals(-1, fileIndexOf("Downloads\\a.mkv"))
  }

  @Test fun knowsWhichPiecesToFetch() {
    // Starts in the middle of the second piece and ends in the middle of the fourth.
    val pieces = Pieces(offset = 1_500, size = 2_000, length = 1_000)
    assertEquals(1, pieces.at(0))
    assertEquals(500, pieces.leftInPiece(0))
    assertEquals(2, pieces.at(500))
    assertEquals(1_000, pieces.leftInPiece(500))
    assertEquals(3, pieces.last)
    assertEquals(500, pieces.leftInPiece(1_500))
    assertEquals(1, pieces.leftInPiece(1_999))
    assertEquals(3, pieces.ahead(0))
    val large = Pieces(0, 40_000_000_000, 16 * 1024 * 1024)
    assertEquals(4, large.ahead(0))
    assertEquals(2384, large.last)
    assertEquals(large.last, large.ahead(39_999_999_999))
  }
}
