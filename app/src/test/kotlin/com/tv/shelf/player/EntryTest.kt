package com.tv.shelf.player

import com.tv.shelf.player.files.Entry
import com.tv.shelf.player.files.Kind
import com.tv.shelf.player.files.Order
import com.tv.shelf.player.files.decodeText
import com.tv.shelf.player.files.freeName
import com.tv.shelf.player.files.isWithin
import com.tv.shelf.player.files.soundsIn
import com.tv.shelf.player.files.videosIn
import com.tv.shelf.player.files.whyNotName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryTest {
  private fun file(path: String, size: Long = 5_000_000, time: Long = 1) = Entry("D", path, isFolder = false, size, time)
  private fun folder(path: String, share: String = "D") = Entry(share, path, isFolder = true)

  @Test fun knowsWhereItIs() {
    val film = file("Films\\Old\\a.mkv")
    assertEquals("a.mkv", film.name)
    assertEquals("Films\\Old", film.folder)
    assertEquals("D:\\Films\\Old\\a.mkv", film.place)
    assertEquals("", file("a.mkv").folder)
    assertEquals("D:", Entry.drive("D").name)
    assertEquals("D:", Entry.drive("pc2:D$").place)
    assertEquals("Media\\x", folder("x", "pc2:Media").place)
    assertEquals(folder("Films\\Old", "pc2:H"), Entry.folderOf(folder("Films\\Old", "pc2:H").id))
    assertEquals(Entry.drive("H"), Entry.folderOf(Entry.drive("H").id))
  }

  @Test fun tellsKindsApart() {
    fun kind(name: String, size: Long = 5_000_000) = file(name, size).kind
    assertEquals(listOf(Kind.Video, Kind.Sound, Kind.Photo, Kind.Torrent, Kind.Text, Kind.Text, Kind.Archive, Kind.Document, Kind.Other, Kind.Other), listOf("a.MKV", "a.mp3", "a.HEIC", "a.torrent", "a.nfo", "a.srt", "a.zip", "a.pdf", "a.exe", "mkv").map { kind(it) })
    // TypeScript, and not a recording.
    assertEquals(Kind.Text, kind("index.ts", 2_000))
    // The dot is in the name of the folder.
    assertEquals("", file("v1.2\\readme").extension)
  }

  @Test fun leavesWindowsAlone() {
    listOf("Windows", "windows\\System32\\x.dll", "Program Files", "Users", "Users\\Ann", "").forEach { assertTrue(it, folder(it).isProtected) }
    listOf("Users\\Ann\\Desktop", "Windows Films", "Films\\Windows", "Downloads").forEach { assertFalse(it, folder(it).isProtected) }
    // Not a whole drive.
    assertFalse(folder("Windows", "Media").isProtected)
    assertTrue(folder("", "Media").isProtected)
  }

  @Test fun sortsFoldersFirst() {
    val all = listOf(file("b10.txt", 1, 3), file("b9.txt", 3, 1), folder("z"), file("a.mkv", 2, 2), folder("c"))
    fun names(order: Order, isDown: Boolean) = order.sort(all, isDown).joinToString(" ") { it.name }
    assertEquals("c z a.mkv b9.txt b10.txt", names(Order.Name, false))
    assertEquals("z c b10.txt b9.txt a.mkv", names(Order.Name, true))
    assertEquals("c z b10.txt a.mkv b9.txt", names(Order.Date, true))
    assertEquals("c z b10.txt a.mkv b9.txt", names(Order.Size, false))
    assertEquals("c z b9.txt b10.txt a.mkv", names(Order.Kind, false))
  }

  @Test fun refusesNamesThatWindowsRefuses() {
    listOf("", " ", "a/b", "a\\b", "what?", "a:b", "x.", "x ", "CON", "nul.txt", "Lpt1.log", "a\tb", "x".repeat(256)).forEach { assertNotNull(it, whyNotName(it)) }
    listOf("a", "Film (2023).mkv", "console", "com10", ".hidden", "x".repeat(255), "Čapek – R.U.R").forEach { assertNull(it, whyNotName(it)) }
  }

  @Test fun findsAFreeName() {
    val taken = setOf("film.mkv", "film (2).mkv", "season 1.5", ".nomedia")
    fun free(name: String, isFolder: Boolean = false) = freeName(name, isFolder) { it.lowercase() in taken }
    assertEquals("Other.mkv", free("Other.mkv"))
    assertEquals("Film (3).mkv", free("Film.mkv"))
    assertEquals("Season 1.5 (2)", free("Season 1.5", isFolder = true))
    assertEquals(".nomedia (2)", free(".nomedia"))
  }

  @Test fun tellsWhatIsInsideAFolder() {
    assertTrue(isWithin("Films", "films\\a"))
    assertTrue(isWithin("Films", "FILMS"))
    assertTrue(isWithin("", "a"))
    assertFalse(isWithin("Films", "Films 2"))
    assertFalse(isWithin("Films\\Old", "Films"))
  }

  @Test fun findsWhatToPlay() {
    val all = listOf(file("F\\Night.2021.mkv"), file("F\\Night.2021.en.srt", 100), file("F\\Other.mp4"), file("F\\01 - Song.mp3"), folder("F\\x.mkv"))
    val videos = videosIn(all)
    assertEquals(listOf("F\\Night.2021.mkv", "F\\Other.mp4"), videos.map { it.path })
    assertEquals(listOf("F\\Night.2021.en.srt"), videos[0].subtitles.map { it.path })
    assertEquals(emptyList<Any>(), videos[1].subtitles)
    assertEquals(listOf("01 - Song"), soundsIn(all).map { it.title.name })
  }

  @Test fun readsTextOfAnyAge() {
    assertEquals("Příliš\nžluťoučký", decodeText("Příliš\r\nžluťoučký".toByteArray()))
    assertEquals("ä", decodeText(byteArrayOf(0xE4.toByte())))
    assertEquals("ä", decodeText(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "ä".toByteArray()))
    assertEquals("hi", decodeText(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "hi".toByteArray(Charsets.UTF_16LE)))
    assertEquals("", decodeText(ByteArray(0)))
    // Cut off in the middle of a letter.
    assertEquals("žž", decodeText("žžž".toByteArray().copyOf(5), isCut = true))
  }
}
