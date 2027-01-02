package com.tv.shelf.player

import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.gdrive.DriveFile
import com.tv.shelf.player.gdrive.DriveTree
import com.tv.shelf.player.smb.FilesOfPc
import com.tv.shelf.player.smb.RemoteEntry
import com.tv.shelf.player.smb.RemoteFiles
import com.tv.shelf.player.smb.VideoScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SeveralPcsTest {
  private class Pc(private val share: String, private vararg val paths: String) : RemoteFiles {
    override fun shareNames() = listOf(share)
    override fun list(share: String, path: String): List<RemoteEntry> {
      assertEquals("asks the PC for its own name of the share", this.share, share)
      return paths.filter { path.isEmpty() || it.startsWith("$path\\") }.map { if (path.isEmpty()) it else it.removePrefix("$path\\") }
        .groupBy { it.substringBefore('\\') }.map { (name, rest) -> RemoteEntry(name, rest.any { '\\' in it }, 100, 1) }
    }
  }
  private fun scan(id: String, pc: Pc): Drive = FilesOfPc(id, pc).let { runBlocking { VideoScanner(it, Dispatchers.Unconfined).scan(it.shareNames().single()) }.single() }
  private val living = PcConfig("10.0.0.1", name = "Living room")
  private val office = PcConfig("10.0.0.2", id = "pc2")

  @Test fun keepsEqualPathsOfTwoPcsApart() {
    val drives = listOf(scan("", Pc("H", "Downloads\\a.mkv")), scan("pc2", Pc("H", "Downloads\\a.mkv")))
    val (first, second) = LibraryState(listOf(living, office), drives).videos
    // The first PC keeps the ids it had before there could be several, and with them the progress.
    assertEquals("H\\Downloads\\a.mkv", first.id)
    assertEquals("pc2:H\\Downloads\\a.mkv", second.id)
    assertEquals(listOf("", "pc2"), listOf(first, second).map { PcShare.pcId(it.share) })
    assertEquals("H:\\Downloads\\a.mkv", second.realPath)
    assertEquals(listOf("H:", "H:"), drives.map { it.label })
  }

  @Test fun findsADownloadsShareOnAnyPc() {
    assertEquals("a.mkv", scan("pc2", Pc("Downloads", "a.mkv")).root.videos.single().path)
  }

  @Test fun namesThePcOnlyWhenThereAreSeveral() {
    val drives = listOf(scan("", Pc("H", "Downloads\\a.mkv")), scan("pc2", Pc("H", "Downloads\\b.mkv")))
    val both = AllInOne(LibraryState(listOf(living, office), drives))
    assertEquals(listOf("Living room", "10.0.0.2"), both.videos.map(both::source))
    val one = AllInOne(LibraryState(listOf(living), drives.take(1)))
    assertEquals("PC", one.source(one.videos.single()))
  }

  @Test fun onlyTheMissingPcFallsBackToDrive() {
    val drives = listOf(scan("", Pc("H", "Downloads\\One.2020.1080p.mkv")), scan("pc2", Pc("H", "Downloads\\Two.2021.1080p.mkv")))
    val onDrive = listOf("One.2020.1080p.mkv", "Two.2021.1080p.mkv").map { DriveFile("id-$it", it, "video/x-matroska", "root", 100) }
    val all = AllInOne(LibraryState(listOf(living, office), drives + DriveTree.build(onDrive, "root"), unreachable = setOf("pc2")))
    assertEquals(2, all.videos.size)
    assertEquals(listOf("H", DriveTree.SHARE), all.videos.map { all.playable(it).share })
  }
}
