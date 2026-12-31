package com.tv.shelf.player

import com.tv.shelf.player.files.Carried
import com.tv.shelf.player.files.Carrier
import com.tv.shelf.player.files.Clash
import com.tv.shelf.player.files.Disk
import com.tv.shelf.player.files.Entry
import com.tv.shelf.player.files.NotPossible
import com.tv.shelf.player.files.Room
import com.tv.shelf.player.smb.RemoteEntry
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarrierTest {
  /** Two drives on one PC and one on another. Folders end with a backslash, and the content of a file is its text. */
  private class Memory(vararg files: Pair<String, String>, private val links: Set<String> = emptySet()) : Disk {
    val all = sortedMapOf(*files)
    var renames = 0
    private fun key(share: String, path: String) = "$share|$path"
    override fun listAll(share: String, path: String): List<RemoteEntry> {
      if (path.isNotEmpty() && key(share, path) + "\\" !in all) throw IOException("no folder $path")
      return all.filterKeys { it.startsWith("$share|") }.map { (k, v) -> k.substringAfter('|') to v }
        .filter { (p, _) -> p.trimEnd('\\').substringBeforeLast('\\', "") == path }
        .map { (p, v) -> RemoteEntry(p.trimEnd('\\').substringAfterLast('\\'), p.endsWith('\\'), v.length.toLong(), v.hashCode().toLong(), isLink = p in links) }
    }
    override fun browse(share: String, path: String) = listAll(share, path)
    override fun find(share: String, path: String) = listAll(share, path.substringBeforeLast('\\', "")).firstOrNull { it.name.equals(path.substringAfterLast('\\'), ignoreCase = true) }
    override fun room(share: String) = Room(100, 200)
    override fun createFolder(share: String, path: String) { check(all.put(key(share, path) + "\\", "") == null) { "$path was there" } }
    override fun rename(share: String, from: String, to: String, replaces: Boolean) {
      renames++
      if (!replaces && find(share, to) != null) throw IOException("$to is there")
      val moved = all.filterKeys { it == key(share, from) || it.startsWith(key(share, from) + "\\") }.toMap()
      if (moved.isEmpty()) throw IOException("no $from")
      moved.keys.forEach(all::remove)
      moved.forEach { (k, v) -> all[key(share, to) + k.removePrefix(key(share, from))] = v }
    }
    var failsAt: String? = null
    var whileCopying: () -> Unit = {}
    override fun copy(fromShare: String, from: String, toShare: String, to: String, onBytes: (Long) -> Unit) {
      check(find(toShare, to) == null) { "$to was there" }
      val text = all[key(fromShare, from)] ?: throw IOException("no $from")
      all[key(toShare, to)] = text.take(1)
      if (failsAt == from) throw IOException("lost")
      onBytes(text.length.toLong())
      all[key(toShare, to)] = text
      whileCopying()
    }
    override fun deleteFile(share: String, path: String) { all.remove(key(share, path)) ?: throw IOException("no $path") }
    override fun deleteEmptyFolder(share: String, path: String) {
      check(listAll(share, path).isEmpty()) { "$path is not empty" }
      all.remove(key(share, path) + "\\")
    }
    override fun read(share: String, path: String) = throw NotImplementedError()
    override fun create(share: String, path: String) = throw NotImplementedError()
    fun entry(share: String, path: String) = Entry.of(share, path.substringBeforeLast('\\', ""), find(share, path)!!)
    fun paths(share: String) = all.keys.filter { it.startsWith("$share|") }.map { it.substringAfter('|') }.toSet()
  }

  private fun Memory.carry(share: String, path: String, toShare: String, to: String, isMove: Boolean, clash: Clash = Clash.KeepBoth): Carried = Carrier(this).run {
    val loads = listOf(load(entry(share, path)))
    if (isMove) move(loads, toShare, to, clash) else copy(loads, toShare, to, clash)
  }
  private fun show() = arrayOf("D|Show\\" to "", "D|Show\\1.mkv" to "one", "D|Show\\S\\" to "", "D|Show\\S\\2.mkv" to "two", "D|Empty\\" to "", "E|In\\" to "")

  @Test fun copiesEverythingAndLeavesTheOriginal() {
    val disk = Memory(*show())
    assertEquals(Carried(files = 2), disk.carry("D", "Show", "E", "In", isMove = false))
    assertEquals(setOf("In\\", "In\\Show\\", "In\\Show\\1.mkv", "In\\Show\\S\\", "In\\Show\\S\\2.mkv"), disk.paths("E"))
    assertEquals(5, disk.paths("D").size)
    assertEquals("two", disk.all["E|In\\Show\\S\\2.mkv"])
  }

  @Test fun movesToAnotherDrive() {
    val disk = Memory(*show())
    val moved = mutableListOf<String>()
    Carrier(disk).run {
      onMoved = { from, share, to -> moved += "${from.path} -> $share|$to" }
      move(listOf(load(disk.entry("D", "Show"))), "E", "", Clash.KeepBoth)
    }
    assertEquals(setOf("Empty\\"), disk.paths("D"))
    assertEquals(setOf("In\\", "Show\\", "Show\\1.mkv", "Show\\S\\", "Show\\S\\2.mkv"), disk.paths("E"))
    assertEquals(listOf("Show\\1.mkv -> E|Show\\1.mkv", "Show\\S\\2.mkv -> E|Show\\S\\2.mkv"), moved.sorted())
  }

  @Test fun onlyRenamesOnTheSameDrive() {
    val disk = Memory(*show())
    disk.carry("D", "Show", "D", "Empty", isMove = true)
    assertEquals(1, disk.renames)
    assertEquals(setOf("Empty\\", "Empty\\Show\\", "Empty\\Show\\1.mkv", "Empty\\Show\\S\\", "Empty\\Show\\S\\2.mkv"), disk.paths("D"))
  }

  @Test fun neverReplacesUnlessAsked() {
    fun after(clash: Clash, isMove: Boolean = false) = Memory("D|a.txt" to "new", "E|A.txt" to "old").also { it.carry("D", "a.txt", "E", "", isMove, clash) }.all.toMap()
    assertEquals(mapOf("D|a.txt" to "new", "E|A.txt" to "old", "E|a (2).txt" to "new"), after(Clash.KeepBoth))
    assertEquals(mapOf("D|a.txt" to "new", "E|A.txt" to "old"), after(Clash.Skip))
    // What was skipped stays where it was.
    assertEquals(mapOf("D|a.txt" to "new", "E|A.txt" to "old"), after(Clash.Skip, isMove = true))
    val replaced = Memory("D|a.txt" to "new", "E|a.txt" to "old").also { it.carry("D", "a.txt", "E", "", isMove = true, Clash.Replace) }
    assertEquals(mapOf("E|a.txt" to "new"), replaced.all.toMap())
  }

  @Test fun makesOneFolderOfTwo() {
    fun disk() = Memory("D|F\\" to "", "D|F\\a" to "new a", "D|F\\b" to "new b", "E|F\\" to "", "E|F\\a" to "old a", "E|F\\c" to "old c")
    val skipped = disk().also { assertEquals(Carried(files = 1, skipped = 1), it.carry("D", "F", "E", "", isMove = true, Clash.Skip)) }
    assertEquals(mapOf("D|F\\" to "", "D|F\\a" to "new a", "E|F\\" to "", "E|F\\a" to "old a", "E|F\\b" to "new b", "E|F\\c" to "old c"), skipped.all.toMap())
    val replaced = disk().also { it.carry("D", "F", "E", "", isMove = true, Clash.Replace) }
    assertEquals(mapOf("E|F\\" to "", "E|F\\a" to "new a", "E|F\\b" to "new b", "E|F\\c" to "old c"), replaced.all.toMap())
    val both = disk().also { it.carry("D", "F", "E", "", isMove = false, Clash.KeepBoth) }
    assertTrue(both.paths("E").containsAll(setOf("F\\a", "F (2)\\a", "F (2)\\b")))
    // On the same drive too, where nobody has looked into the folder before.
    val same = Memory("D|x\\" to "", "D|x\\F\\" to "", "D|x\\F\\a" to "new", "D|F\\" to "", "D|F\\b" to "old")
    Carrier(same).run { move(listOf(com.tv.shelf.player.files.Load(same.entry("D", "x\\F"), emptyList())), "D", "", Clash.Replace) }
    assertEquals(setOf("x\\", "F\\", "F\\a", "F\\b"), same.paths("D"))
  }

  @Test fun neverTurnsAFolderIntoAFile() {
    val disk = Memory("D|a" to "file", "E|a\\" to "", "E|a\\x" to "x")
    disk.carry("D", "a", "E", "", isMove = false, Clash.Replace)
    assertEquals(setOf("a\\", "a\\x", "a (2)"), disk.paths("E"))
  }

  @Test fun copiesNextToTheOriginal() {
    val disk = Memory("D|a.txt" to "a")
    disk.carry("D", "a.txt", "D", "", isMove = false, Clash.Replace)
    assertEquals(setOf("a.txt", "a (2).txt"), disk.paths("D"))
    // Moving it to where it is does nothing.
    disk.carry("D", "a.txt", "D", "", isMove = true)
    assertEquals(setOf("a.txt", "a (2).txt"), disk.paths("D"))
  }

  @Test fun refusesToPutAFolderIntoItself() {
    val disk = Memory(*show())
    listOf("Show", "show\\S").forEach { to -> listOf(true, false).forEach { assertThrows(NotPossible::class.java) { disk.carry("D", "Show", "D", to, it) } } }
    assertEquals(5, disk.paths("D").size)
  }

  @Test fun losesNothingWhenTheConnectionIsLost() {
    val disk = Memory("D|F\\" to "", "D|F\\a" to "new a", "D|F\\b" to "new b", "E|F\\" to "", "E|F\\b" to "old b").apply { failsAt = "F\\b" }
    assertThrows(IOException::class.java) { disk.carry("D", "F", "E", "", isMove = true, Clash.Replace) }
    // The first one has moved, and of the second one neither the old nor the new is harmed.
    assertEquals(mapOf("D|F\\" to "", "D|F\\b" to "new b", "E|F\\" to "", "E|F\\a" to "new a", "E|F\\b" to "old b"), disk.all.toMap())
  }

  @Test fun keepsWhatChangesOnTheWay() {
    val disk = Memory("D|a" to "one", "E|In\\" to "")
    disk.whileCopying = { disk.all["D|a"] = "one and more" }
    assertEquals(Carried(files = 1, changed = 1), disk.carry("D", "a", "E", "In", isMove = true))
    assertEquals("one and more", disk.all["D|a"])
  }

  @Test fun leavesLinksOut() {
    val disk = Memory("D|F\\" to "", "D|F\\link\\" to "", "D|F\\a" to "a", links = setOf("F\\link\\"))
    assertEquals(Carried(files = 1, links = 1), disk.carry("D", "F", "E", "", isMove = true))
    assertEquals(setOf("F\\", "F\\link\\"), disk.paths("D"))
    assertEquals(setOf("F\\", "F\\a"), disk.paths("E"))
  }

  @Test fun findsClashes() {
    val disk = Memory("D|a" to "1", "D|b" to "1", "E|A" to "2")
    val both = listOf(disk.entry("D", "a"), disk.entry("D", "b"))
    assertEquals(listOf("a"), Carrier(disk).clashes(both, "E", "").map { it.name })
    assertEquals(emptyList<Entry>(), Carrier(disk).clashes(both, "D", ""))
  }
}
