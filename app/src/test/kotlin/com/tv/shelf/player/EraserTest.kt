package com.tv.shelf.player

import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.smb.Doomed
import com.tv.shelf.player.smb.DoomedFile
import com.tv.shelf.player.smb.PartlyDeleted
import com.tv.shelf.player.smb.ErasableFiles
import com.tv.shelf.player.smb.Eraser
import com.tv.shelf.player.smb.NotDeletable
import com.tv.shelf.player.smb.RemoteEntry
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EraserTest {
  /** Folders end with a backslash. */
  private class Disk(vararg paths: String, private val links: Set<String> = emptySet()) : ErasableFiles {
    val all = paths.toMutableSet()
    override fun listAll(share: String, path: String) = all.map { it.trimEnd('\\') to it.endsWith('\\') }
      .filter { (p, _) -> p.substringBeforeLast('\\', "") == path }
      .map { (p, isFolder) -> RemoteEntry(p.substringAfterLast('\\'), isFolder, 10, 1, isLink = p in links) }
    override fun deleteFile(share: String, path: String) { if (!all.remove(path)) throw IOException("no $path") }
    override fun deleteEmptyFolder(share: String, path: String) {
      if (listAll(share, path).isNotEmpty()) throw IOException("not empty")
      if (!all.remove("$path\\")) throw IOException("no $path")
    }
  }

  private val root = "Downloads"
  private fun file(path: String) = DoomedFile(path, 10, 1)
  private fun video(path: String, size: Long = 10) = Video("D", path, VideoTitle(path, null), size, 1)
  private fun eraser(disk: ErasableFiles) = Eraser(disk, "D", root, pause = {})

  @Test fun countsEverythingAndDeletesOnlyThat() {
    val disk = Disk("Downloads\\", "Downloads\\A\\", "Downloads\\A\\1.mkv", "Downloads\\A\\notes.docx", "Downloads\\A\\B\\", "Downloads\\A\\B\\2.mp4", "Downloads\\AB\\", "Downloads\\AB\\3.mkv", "Private\\", "Private\\x.txt")
    val eraser = eraser(disk)
    val doomed = eraser.folder("Downloads\\A")
    assertEquals(2, doomed.videoCount)
    assertEquals(3, doomed.files.size)
    assertEquals(30L, doomed.bytes)
    eraser.erase(doomed)
    assertEquals(setOf("Downloads\\", "Downloads\\AB\\", "Downloads\\AB\\3.mkv", "Private\\", "Private\\x.txt"), disk.all)
  }

  @Test fun neverLeavesDownloads() {
    listOf("Downloads", "", "Private", "Private\\x", "DownloadsX\\a", "Downloads\\..\\Private", "Downloads\\", "Downloads\\\\a", "Downloads\\a/../../x").forEach { assertFalse(it, Eraser.isInside(root, it)) }
    assertTrue(Eraser.isInside(root, "Downloads\\a"))
    // The share is the Downloads folder itself.
    assertTrue(Eraser.isInside("", "a"))
    assertFalse(Eraser.isInside("", ""))
    val disk = Disk("Downloads\\", "Downloads\\a.mkv", "Private\\x.txt")
    val eraser = eraser(disk)
    assertThrows(NotDeletable::class.java) { eraser.folder("Downloads") }
    // Checked before the first file is touched.
    assertThrows(NotDeletable::class.java) { eraser.erase(Doomed("D", listOf(file("Downloads\\a.mkv"), file("Private\\x.txt")), emptyList())) }
    assertEquals(3, disk.all.size)
  }

  @Test fun refusesFoldersWithLinks() {
    val disk = Disk("Downloads\\A\\", "Downloads\\A\\link\\", links = setOf("Downloads\\A\\link"))
    assertThrows(NotDeletable::class.java) { eraser(disk).folder("Downloads\\A") }
  }

  @Test fun keepsWhatWasAddedInTheMeantime() {
    val disk = Disk("Downloads\\A\\", "Downloads\\A\\1.mkv")
    val eraser = eraser(disk)
    val doomed = eraser.folder("Downloads\\A")
    disk.all += "Downloads\\A\\new.docx"
    assertThrows(IOException::class.java) { eraser.erase(doomed) }
    assertEquals(setOf("Downloads\\A\\", "Downloads\\A\\new.docx"), disk.all)
  }

  @Test fun tidiesUpTheFolderOfAFilm() {
    fun film(vararg rest: String): Set<String> {
      val disk = Disk("Downloads\\", "Downloads\\Film\\", "Downloads\\Film\\f.mkv", *rest)
      eraser(disk).run { erase(video(video("Downloads\\Film\\f.mkv"))) }
      return disk.all
    }
    assertEquals(setOf("Downloads\\"), film())
    assertEquals(setOf("Downloads\\"), film("Downloads\\Film\\f.en.srt"))
    assertEquals(setOf("Downloads\\", "Downloads\\Film\\", "Downloads\\Film\\poster.jpg"), film("Downloads\\Film\\poster.jpg"))
  }

  @Test fun leavesTheSubtitlesOfOthers() {
    fun gone(vararg rest: String) = eraser(Disk("Downloads\\", "Downloads\\A.mkv", *rest.map { "Downloads\\$it" }.toTypedArray())).video(video("Downloads\\A.mkv")).files.drop(1).map { it.name }.toSet()
    assertEquals(setOf("A.srt", "A.en.srt"), gone("A.srt", "A.en.srt", "Other.srt", "English.srt"))
    // Another version, and a second part.
    assertEquals(emptySet<String>(), gone("A.mp4", "A.srt"))
    assertEquals(setOf("A.srt"), gone("A.Part2.mkv", "A.srt", "A.Part2.srt"))
  }

  @Test fun deletesNothingThatHasChanged() {
    val disk = Disk("Downloads\\", "Downloads\\a.mkv", "Downloads\\b.mkv", links = setOf("Downloads\\b.mkv"))
    assertThrows(NotDeletable::class.java) { eraser(disk).video(video("Downloads\\a.mkv", size = 11)) }
    assertThrows(NotDeletable::class.java) { eraser(disk).video(video("Downloads\\b.mkv")) }
    assertThrows(NotDeletable::class.java) { eraser(disk).video(video("Downloads\\c.mkv")) }
    // While the question was on the screen.
    assertThrows(NotDeletable::class.java) { eraser(disk).erase(Doomed("D", listOf(file("Downloads\\a.mkv"), file("Downloads\\b.mkv")), emptyList())) }
    assertEquals(3, disk.all.size)
  }

  @Test fun followsNoLinksOnTheWay() {
    val disk = Disk("Downloads\\", "Downloads\\A\\", "Downloads\\A\\a.mkv", links = setOf("Downloads\\A"))
    assertThrows(NotDeletable::class.java) { eraser(disk).video(video("Downloads\\A\\a.mkv")) }
    assertThrows(NotDeletable::class.java) { eraser(disk).erase(Doomed("D", listOf(file("Downloads\\A\\a.mkv")), emptyList())) }
  }

  @Test fun saysHowMuchIsGone() {
    val disk = Disk("Downloads\\A\\", "Downloads\\A\\1.mkv", "Downloads\\A\\2.mkv")
    val locked = object : ErasableFiles by disk {
      override fun deleteFile(share: String, path: String) = if (path.endsWith("2.mkv")) throw IOException("in use") else disk.deleteFile(share, path)
    }
    val doomed = eraser(locked).folder("Downloads\\A")
    val some = assertThrows(PartlyDeleted::class.java) { eraser(locked).erase(doomed) }
    assertEquals(1, some.count)
    assertFalse(some.all)
  }

  @Test fun saysWhenOnlyTheFolderIsLeft() {
    val disk = Disk("Downloads\\A\\", "Downloads\\A\\1.mkv", "Downloads\\A\\2.mkv")
    val locked = object : ErasableFiles by disk {
      override fun deleteEmptyFolder(share: String, path: String) = throw IOException("no permission")
    }
    val doomed = eraser(locked).folder("Downloads\\A")
    val all = assertThrows(PartlyDeleted::class.java) { eraser(locked).erase(doomed) }
    assertEquals(2, all.count)
    assertTrue(all.all)
  }

  @Test fun removesItFromTheLibrary() {
    val b = Folder("D", "Downloads\\A\\B", "B", emptyList(), listOf(video("Downloads\\A\\B\\2.mp4")))
    val a = Folder("D", "Downloads\\A", "A", listOf(b), listOf(video("Downloads\\A\\1.mkv")))
    val all = Folder("D", root, root, listOf(a), listOf(video("Downloads\\3.mkv")))
    assertEquals(2, all.without(Doomed("D", listOf(file("Downloads\\A\\1.mkv")), emptyList())).videoCount)
    // Nothing is left in A, so it goes too.
    assertTrue(all.without(Doomed("D", listOf(file("Downloads\\A\\1.mkv"), file("Downloads\\A\\B\\2.mp4")), emptyList())).folders.isEmpty())
  }
}
