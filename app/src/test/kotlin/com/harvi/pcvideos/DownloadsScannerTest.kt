package com.harvi.pcvideos

import com.harvi.pcvideos.data.Drive
import com.harvi.pcvideos.data.LibraryState
import com.harvi.pcvideos.data.PcConfig
import com.harvi.pcvideos.smb.DownloadsScanner
import com.harvi.pcvideos.smb.RemoteEntry
import com.harvi.pcvideos.smb.RemoteFiles
import com.harvi.pcvideos.smb.SmbPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadsScannerTest {
  /** Builds a share from full paths and records which folders were read. */
  private class FakeFiles(private vararg val paths: String) : RemoteFiles {
    val listed = mutableListOf<String>()
    override fun shareNames() = listOf("D")
    override fun list(share: String, path: String): List<RemoteEntry> {
      listed += path
      val prefix = if (path.isEmpty()) "" else "$path\\"
      return paths.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
        .groupBy { it.substringBefore('\\') }
        .map { (name, rest) -> RemoteEntry(name, rest.any { '\\' in it }, 1, 1) }
    }
  }

  private fun scan(vararg paths: String, share: String = "D"): Drive? = DownloadsScanner(FakeFiles(*paths)).scan(share)

  @Test fun readsOnlyDownloads() {
    val files = FakeFiles("Downloads\\a.mkv", "Movies\\b.mkv", "c.mkv", "Work\\Downloads\\d.mkv")
    val drive = DownloadsScanner(files).scan("D")!!
    assertEquals(listOf("a"), drive.downloads.allVideos().map { it.title.name }.toList())
    assertEquals(listOf("", "Downloads"), files.listed)
    assertEquals("D:", drive.label)
  }

  @Test fun acceptsSingularAndAnyCase() {
    assertEquals(1, scan("DOWNLOAD\\a.mkv")!!.downloads.videoCount)
    assertNull(scan("Movies\\a.mkv"))
  }

  @Test fun downloadsSharedDirectly() {
    assertEquals("a.mkv", scan("a.mkv", share = "Downloads")!!.downloads.videos.single().path)
  }

  @Test fun unwrapsSingleVideoFoldersAndDropsEmptyOnes() {
    val root = scan(
      "Downloads\\Film.2020.1080p\\Film.2020.1080p.mkv",
      "Downloads\\Film.2020.1080p\\English.srt",
      "Downloads\\Film.2020.1080p\\Sample\\film-sample.mkv",
      "Downloads\\Show\\Show.S01E10.mkv",
      "Downloads\\Show\\Show.S01E02.mkv",
      "Downloads\\Show\\Show.S01E02.en.srt",
      "Downloads\\Docs\\readme.txt",
      "Downloads\\half.mkv.part",
    )!!.downloads
    assertEquals(listOf("Film (2020)"), root.videos.map { it.title.name })
    assertEquals(listOf("English"), root.videos.single().subtitles.map { it.label })
    assertEquals(listOf("Show"), root.folders.map { it.name })
    val episodes = root.folders.single().videos
    assertEquals(listOf("Show S01E02", "Show S01E10"), episodes.map { it.title.name })
    assertEquals(listOf("en"), episodes[0].subtitles.map { it.label })
    assertEquals(0, episodes[1].subtitles.size)
  }

  @Test fun tidiesFolderNames() {
    val root = scan("Downloads\\Some.Show.S01.1080p.WEB\\1.mkv", "Downloads\\Some.Show.S01.1080p.WEB\\2.mkv")!!.downloads
    assertEquals("Some Show S01", root.folders.single().name)
  }

  @Test fun onlyFoldersPlayOn() {
    val drive = scan("Downloads\\a.mkv", "Downloads\\b.mkv", "Downloads\\Show\\1.mkv", "Downloads\\Show\\2.mkv")!!
    val state = LibraryState(PcConfig("pc"), listOf(drive))
    val (loose, episode) = state.videos.first { it.path.endsWith("a.mkv") } to state.videos.first { it.path.endsWith("1.mkv") }
    assertEquals(1, state.queueFor(loose).size)
    assertEquals(2, state.queueFor(episode).size)
  }

  @Test fun choosesDriveShares() {
    assertEquals(
      listOf("D", "E\$", "Media"),
      SmbPool.pickDriveShares(listOf("ADMIN\$", "D", "D\$", "E\$", "IPC\$", "Media", "print\$")),
    )
  }
}
