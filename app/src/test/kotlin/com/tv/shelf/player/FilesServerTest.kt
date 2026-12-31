package com.tv.shelf.player

import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.files.Carrier
import com.tv.shelf.player.files.Clash
import com.tv.shelf.player.files.Disks
import com.tv.shelf.player.files.Entry
import com.tv.shelf.player.files.explain
import com.tv.shelf.player.smb.Eraser
import com.tv.shelf.player.smb.SmbPool
import java.io.IOException
import java.util.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Test

/**
 * Changes files on a real SMB server, all of them in a new folder that is gone afterwards. Skipped unless SMB_TEST_HOST,
 * SMB_TEST_USER and SMB_TEST_PASSWORD are set, and SMB_TEST_SHARES with two shares that may be written to, such as "D,Media".
 */
class FilesServerTest {
  private lateinit var pools: Map<String, SmbPool>
  private lateinit var disk: Disks
  private lateinit var first: String
  private lateinit var second: String
  /** The same server once more, as if it was another PC. */
  private val other get() = PcShare.of("pc2", first)
  private val root = "tvshelf-test-${System.nanoTime()}"

  @Before fun connect() {
    assumeNotNull(System.getenv("SMB_TEST_HOST"), System.getenv("SMB_TEST_SHARES"))
    val config = PcConfig(System.getenv("SMB_TEST_HOST")!!, System.getenv("SMB_TEST_USER").orEmpty(), System.getenv("SMB_TEST_PASSWORD").orEmpty())
    val (a, b) = System.getenv("SMB_TEST_SHARES")!!.split(',')
    first = a
    second = b
    pools = mapOf("" to SmbPool(config), "pc2" to SmbPool(config.copy(id = "pc2")))
    disk = Disks(pools::getValue)
    listOf(first, second).forEach { disk.createFolder(it, root) }
  }

  @After fun tidy() {
    if (!::disk.isInitialized) return
    listOf(first, second).forEach { share -> Eraser(disk, share, "").run { erase(folder(root)) } }
    pools.values.forEach { it.close() }
  }

  private val big = ByteArray(40_000_003).also(Random(1)::nextBytes)
  private fun write(share: String, path: String, bytes: ByteArray) = disk.create(share, path).use { target ->
    var at = 0
    while (at < bytes.size) bytes.copyOfRange(at, minOf(at + 1_000_000, bytes.size)).let { target.write(it, it.size, at.toLong()); at += it.size }
  }
  private fun read(share: String, path: String) = disk.read(share, path).use { it.readBytes() }
  private fun entry(share: String, path: String) = Entry.of(share, path.substringBeforeLast('\\', ""), disk.find(share, path)!!)
  private fun names(share: String, path: String) = disk.browse(share, path).map { it.name }.toSet()

  @Test fun copiesOnThePcAndThroughTheDevice() {
    write(first, "$root\\big.bin", big)
    pools.getValue("").setTime(first, "$root\\big.bin", 1_600_000_000_000)
    val from = entry(first, "$root\\big.bin")
    assertEquals(1_600_000_000_000, from.modifiedMillis)
    val pieces = mutableListOf<Long>()
    val carrier = Carrier(disk, onBytes = { pieces += it })
    carrier.copy(listOf(carrier.load(from)), second, root, Clash.KeepBoth)
    assertEquals(big.size.toLong(), pieces.sum())
    // Nothing that large goes over the network at once, so the PC has done it by itself, also from one drive to another.
    assertEquals(3, pieces.size)
    // The same file has another name there, because it is there already.
    carrier.copy(listOf(carrier.load(from)), other, root, Clash.KeepBoth)
    assertEquals(setOf("big.bin", "big (2).bin"), names(first, root))
    listOf(second to "big.bin", first to "big (2).bin").forEach { (share, name) ->
      assertArrayEquals(big, read(share, "$root\\$name"))
      assertEquals(1_600_000_000_000, disk.find(share, "$root\\$name")!!.modifiedMillis)
    }
  }

  @Test fun movesFoldersAndReplacesFiles() {
    listOf("a", "a\\b").forEach { disk.createFolder(first, "$root\\$it") }
    write(first, "$root\\a\\1.txt", "one".toByteArray())
    write(first, "$root\\a\\b\\Ünïcödé.txt", "two".toByteArray())
    write(first, "$root\\a\\b\\empty", ByteArray(0))
    disk.createFolder(second, "$root\\A")
    write(second, "$root\\A\\1.TXT", "old".toByteArray())
    val carrier = Carrier(disk)
    assertEquals(listOf("a"), carrier.clashes(listOf(entry(first, "$root\\a")), second, root).map { it.name })
    assertEquals(3, carrier.move(listOf(carrier.load(entry(first, "$root\\a"))), second, root, Clash.Replace).files)
    assertEquals(emptySet<String>(), names(first, root))
    assertEquals("one", String(read(second, "$root\\A\\1.txt")))
    assertEquals(setOf("Ünïcödé.txt", "empty"), names(second, "$root\\A\\b"))
    // On one drive that is only another name.
    carrier.move(listOf(carrier.load(entry(second, "$root\\A\\b"))), second, root, Clash.KeepBoth)
    assertEquals(setOf("A", "b"), names(second, root))
  }

  @Test fun renamesAndExplains() {
    write(first, "$root\\a.txt", "a".toByteArray())
    write(first, "$root\\b.txt", "b".toByteArray())
    val taken = assertThrows(IOException::class.java) { disk.rename(first, "$root\\a.txt", "$root\\b.txt") }
    assertEquals("There is something with this name already.", explain(taken, "The PC"))
    disk.rename(first, "$root\\a.txt", "$root\\A.txt")
    assertEquals(setOf("A.txt", "b.txt"), names(first, root))
    assertNull(disk.find(first, "$root\\none"))
    assertNull(disk.find(first, "$root\\none\\none"))
    assertEquals("There is something with this name already.", explain(assertThrows(IOException::class.java) { disk.createFolder(first, root) }, "The PC"))
    assertEquals("It is not there any more.", explain(assertThrows(IOException::class.java) { disk.browse(first, "$root\\none") }, "The PC"))
    disk.room(first).let { assertTrue(it.totalBytes > it.freeBytes && it.freeBytes > 0) }
  }

  @Test fun stopsAndTidiesUp() {
    write(first, "$root\\big.bin", big)
    listOf(second, other).forEach { to ->
      val carrier = Carrier(disk, onBytes = { throw IllegalStateException("stopped") })
      assertThrows(IllegalStateException::class.java) { carrier.move(listOf(carrier.load(entry(first, "$root\\big.bin"))), to, if (to == other) "" else root, Clash.KeepBoth) }
    }
    assertEquals(setOf("big.bin"), names(first, root))
    assertEquals(emptySet<String>(), names(second, root))
    assertTrue(names(first, "").none { it.startsWith("big") })
  }
}
