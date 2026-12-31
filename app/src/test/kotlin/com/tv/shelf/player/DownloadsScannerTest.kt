package com.tv.shelf.player

import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.smb.DownloadsScanner
import com.tv.shelf.player.smb.RemoteEntry
import com.tv.shelf.player.smb.RemoteFiles
import com.tv.shelf.player.smb.SmbPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadsScannerTest {
  /** Builds a share from full paths and records which folders were read. */
  private class FakeFiles(private vararg val paths: String, private val hidden: Set<String> = emptySet(), private val sizes: Map<String, Long> = emptyMap()) : RemoteFiles {
    val listed = mutableListOf<String>()
    override fun shareNames() = listOf("D")
    override fun list(share: String, path: String): List<RemoteEntry> {
      listed += path
      val prefix = if (path.isEmpty()) "" else "$path\\"
      return paths.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
        .groupBy { it.substringBefore('\\') }
        .map { (name, rest) -> RemoteEntry(name, rest.any { '\\' in it }, sizes[prefix + name] ?: 1, 1, isHidden = prefix + name in hidden) }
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

  @Test fun neverReadsHiddenFolders() {
    val files = FakeFiles(
      "Downloads\\a.mkv",
      "Downloads\\Private\\b.mkv",
      "Downloads\\Private\\Inner\\c.mkv",
      "Downloads\\.cache\\d.mkv",
      "Downloads\\Show\\Extras\\e.mkv",
      "Downloads\\Show\\1.mkv",
      hidden = setOf("Downloads\\Private", "Downloads\\Show\\Extras"),
    )
    val root = DownloadsScanner(files).scan("D")!!.downloads
    assertEquals(setOf("Downloads\\a.mkv", "Downloads\\Show\\1.mkv"), root.allVideos().map { it.path }.toSet())
    assertEquals(listOf("", "Downloads", "Downloads\\Show"), files.listed)
  }

  @Test fun leavesOutTypeScriptCode() {
    val files = FakeFiles(
      "Downloads\\project\\index.ts", "Downloads\\project\\types.d.mts", "Downloads\\Recording.ts", "Downloads\\clip.mp4",
      sizes = mapOf("Downloads\\project\\index.ts" to 999_999, "Downloads\\Recording.ts" to 1_000_000),
    )
    val root = DownloadsScanner(files).scan("D")!!.downloads
    assertEquals(listOf("clip", "Recording"), root.videos.map { it.title.name })
    assertEquals(0, root.folders.size)
  }

  @Test fun neverReadsCodeLibraries() {
    val files = FakeFiles("Downloads\\project\\node_modules\\lib\\demo.mp4", "Downloads\\project\\intro.mp4")
    assertEquals(listOf("intro"), DownloadsScanner(files).scan("D")!!.downloads.allVideos().map { it.title.name }.toList())
    assertEquals(listOf("", "Downloads", "Downloads\\project"), files.listed)
  }

  @Test fun ignoresHiddenDownloadsFolder() {
    assertNull(DownloadsScanner(FakeFiles("Downloads\\a.mkv", hidden = setOf("Downloads"))).scan("D"))
  }

  @Test fun tidiesFolderNames() {
    val root = scan("Downloads\\Some.Show.S01.1080p.WEB\\1.mkv", "Downloads\\Some.Show.S01.1080p.WEB\\2.mkv")!!.downloads
    assertEquals("Some Show S01", root.folders.single().name)
  }

  @Test fun onlyFoldersPlayOn() {
    val drive = scan("Downloads\\a.mkv", "Downloads\\b.mkv", "Downloads\\Show\\1.mkv", "Downloads\\Show\\2.mkv")!!
    val state = LibraryState(listOf(PcConfig("pc")), listOf(drive))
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
