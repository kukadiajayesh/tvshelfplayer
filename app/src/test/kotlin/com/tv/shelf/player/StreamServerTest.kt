package com.tv.shelf.player

import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.player.OpenFile
import com.tv.shelf.player.player.OtherPlayers
import com.tv.shelf.player.player.PositionOutOfRange
import com.tv.shelf.player.player.SharedFile
import com.tv.shelf.player.player.StreamServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamServerTest {
  private val film = ByteArray(1_000_000) { (it * 31 % 251).toByte() }
  private var openFiles = 0
  /** Position at which the connection to the PC breaks, once. */
  private var breaksAt = Int.MAX_VALUE
  private var isPcOff = false

  private val server = StreamServer { file, position ->
    if (isPcOff) throw IOException("off")
    val bytes = if (file.address == "film") film else file.address.toByteArray()
    if (position > bytes.size) throw PositionOutOfRange()
    openFiles++
    object : OpenFile {
      private var at = position.toInt()
      override val length = bytes.size - position
      override fun read(buffer: ByteArray): Int {
        if (at >= breaksAt) { breaksAt = Int.MAX_VALUE; throw IOException("lost") }
        if (at == bytes.size) return -1
        val count = minOf(buffer.size, bytes.size - at, 70_000)
        bytes.copyInto(buffer, 0, at, at + count)
        at += count
        return count
      }
      override fun close() { openFiles-- }
    }
  }

  @After fun close() = server.close()

  private fun get(url: String, range: String? = null, method: String = "GET") = (URL(url).openConnection() as HttpURLConnection).apply {
    requestMethod = method
    if (range != null) setRequestProperty("Range", range)
  }
  private val HttpURLConnection.body get() = inputStream.use { it.readBytes() }
  private fun offerFilm() = server.offer(listOf(SharedFile("Film & Co 100% [4K].mkv", "video/x-matroska", "film"))).single()

  @Test fun `sends the whole file, a part, the rest and the end`() {
    val url = offerFilm()
    get(url).run {
      assertEquals(200, responseCode)
      assertEquals("video/x-matroska", contentType)
      assertEquals("bytes", getHeaderField("Accept-Ranges"))
      assertArrayEquals(film, body)
    }
    get(url, "bytes=100-300099").run {
      assertEquals(206, responseCode)
      assertEquals("bytes 100-300099/1000000", getHeaderField("Content-Range"))
      assertArrayEquals(film.copyOfRange(100, 300_100), body)
    }
    assertArrayEquals(film.copyOfRange(999_000, 1_000_000), get(url, "bytes=999000-").body)
    assertArrayEquals(film.copyOfRange(999_990, 1_000_000), get(url, "bytes=-10").body)
    assertArrayEquals(film.copyOfRange(999_990, 1_000_000), get(url, "bytes=999990-5000000").body)
    get(url, method = "HEAD").run {
      assertEquals(200, responseCode)
      assertEquals(1_000_000, contentLength)
    }
    get(url, "bytes=1000000-").run { assertEquals(416, responseCode) }
    get(url, "bytes=2000000-").run { assertEquals(416, responseCode) }
  }

  @Test fun `carries on when the PC drops the connection in the middle`() {
    val url = offerFilm()
    breaksAt = 400_000
    assertArrayEquals(film, get(url).body)
  }

  @Test fun `gives nothing to whoever does not know the address`() {
    val url = offerFilm()
    val root = URL(url).run { "$protocol://$host:$port" }
    assertEquals("127.0.0.1", URL(url).host)
    assertEquals(404, get("$root/").responseCode)
    assertEquals(404, get("$root/film.mkv").responseCode)
    assertEquals("subtitles that MX Player hopes for", 404, get(url.replace(".mkv", ".srt")).responseCode)
    assertEquals("the folder", 404, get(url.substringBeforeLast('/')).responseCode)
    assertEquals("escaped less than by us", 200, get(url.replace("%26", "&")).responseCode)
    val hindi = server.offer(listOf(SharedFile("हनुमान + 1.mkv", "video/x-matroska", "film"))).single()
    assertEquals("other letters", 200, get(hindi).responseCode)
    val next = offerFilm()
    assertEquals("the address from before is no longer valid", 404, get(url).responseCode)
    assertEquals(200, get(next).responseCode)
    isPcOff = true
    assertEquals(503, get(next).responseCode)
  }

  @Test fun `has a subtitle next to the film and closes what it opened`() {
    val (_, subtitle) = server.offer(listOf(SharedFile("a.mkv", "video/x-matroska", "film"), SharedFile("a.srt", "application/x-subrip", "Hello")))
    assertEquals("Hello", get(subtitle).body.decodeToString())
    // A player that hangs up in the middle.
    get(offerFilm()).run { inputStream.read(); disconnect() }
    val end = System.nanoTime() + 5_000_000_000
    while ((openFiles > 0 || server.isConnected) && System.nanoTime() < end) Thread.sleep(20)
    assertEquals(0, openFiles)
    assertFalse(server.isConnected)
    val idle = server.idleMillis
    Thread.sleep(30)
    assertTrue(server.idleMillis > idle)
    server.close()
    assertEquals("works again after a rest", 200, get(offerFilm()).responseCode)
  }

  @Test fun `understands what players report`() {
    fun watched(before: Progress? = null, vararg extras: Pair<String, Any>) = OtherPlayers.watched(before, isOk = true, openMs = 10_000) { extras.toMap()[it] }
    assertEquals(60_000L to 900_000L, watched(null, "position" to 60_000, "duration" to 900_000, "end_by" to "user"))
    assertEquals(60_000L to 900_000L, watched(null, "extra_position" to 60_000L, "extra_duration" to 900_000L))
    assertEquals(900_000L to 900_000L, watched(null, "duration" to 900_000, "end_by" to "playback_completion"))
    assertEquals(500L to 500L, watched(Progress(100, 500, 1), "end_by" to "playback_completion"))
    assertNull(watched(Progress(100, 500, 1)))
    assertEquals("finished on the first go", 1L to 1L, watched(null, "end_by" to "playback_completion"))
    assertNull("closed while loading", watched(null, "extra_position" to 0L, "extra_duration" to 900_000L))
    val atEnd = mapOf<String, Any>("extra_position" to 0L, "extra_duration" to 0L)
    assertEquals("VLC at the end", 500L to 500L, OtherPlayers.watched(Progress(100, 500, 1), isOk = true, openMs = 1_800_000, extra = atEnd::get))
    assertNull("VLC with an error", OtherPlayers.watched(Progress(100, 500, 1), isOk = false, openMs = 1_800_000, extra = atEnd::get))
  }
}
