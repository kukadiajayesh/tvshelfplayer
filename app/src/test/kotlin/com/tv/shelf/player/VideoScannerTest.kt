package com.tv.shelf.player

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMB2MessageCommandCode
import com.hierynomus.mssmb2.SMBApiException
import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcPlace
import com.tv.shelf.player.smb.RemoteEntry
import com.tv.shelf.player.smb.RemoteFiles
import com.tv.shelf.player.smb.SmbPool
import com.tv.shelf.player.smb.VideoScanner
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoScannerTest {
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

  private fun look(files: FakeFiles, path: String = "", share: String = "D"): List<Drive> = runBlocking { VideoScanner(files, Dispatchers.Unconfined).scan(share, path) }
  private fun scan(vararg paths: String, share: String = "D"): Drive = look(FakeFiles(*paths), share = share).single()
  private fun List<Drive>.found() = map { drive -> drive.root.path to drive.root.allVideos().map { it.path.substringAfterLast('\\') }.toList() }

  @Test fun looksThroughTheWholeDrive() {
    val files = FakeFiles(
      "c.mkv", "Downloads\\a.mkv", "MOVIES\\b.mkv", "Show\\1.mkv", "Show\\2.mkv", "Empty\\x.txt",
      "Windows\\Media\\w.mp4", "Program Files\\Game\\intro.mp4", "\$Recycle.Bin\\gone.mkv", "System\\s.mkv",
      "Users\\me\\Videos\\v.mkv", "Users\\me\\Course\\l1.mp4", "Users\\me\\Course\\l2.mp4",
      hidden = setOf("System"),
    )
    val drives = look(files)
    assertEquals(
      listOf("Downloads" to listOf("a.mkv"), "MOVIES" to listOf("b.mkv"), "Users\\me\\Videos" to listOf("v.mkv"), "Users\\me" to listOf("l1.mp4", "l2.mp4"), "" to listOf("c.mkv", "1.mkv", "2.mkv")),
      drives.found(),
    )
    assertEquals(listOf("D:"), drives.map { it.label }.distinct())
    assertEquals(listOf("Show"), drives.last().root.folders.map { it.name })
    assertEquals(emptyList<String>(), files.listed.filter { "Windows" in it || "Program" in it || "Recycle" in it || "System" in it })
    // Once each.
    assertEquals(files.listed.distinct(), files.listed)
  }

  @Test fun looksOnlyInAChosenFolder() {
    val files = FakeFiles("Downloads\\a.mkv", "Films\\Old\\b.mkv", "Films\\Old\\c.mkv", "Films\\d.mkv")
    assertEquals(listOf("Films" to listOf("d.mkv", "b.mkv", "c.mkv")), look(files, "Films").found())
    assertEquals(listOf("Films", "Films\\Old"), files.listed)
    // Also one that would be left out otherwise.
    assertEquals(listOf("Windows\\Media" to listOf("w.mp4")), look(FakeFiles("Windows\\Media\\w.mp4"), "Windows\\Media").found())
  }

  @Test fun leavesOutProgramsAndProjects() {
    val files = FakeFiles(
      "Games\\Racer\\racer.exe", "Games\\Racer\\movies\\intro.mp4", "App\\core.dll", "App\\demo.mp4", "App\\x\\y.mp4", "Code\\site\\package.json", "Code\\site\\public\\hero.mp4",
      "Course\\1.mp4", "Course\\player.exe", "Downloads\\Tool\\tool.dll", "Downloads\\Tool\\help.mp4",
    )
    assertEquals(listOf("Downloads" to listOf("help.mp4"), "" to listOf("1.mp4")), look(files).found())
    assertEquals(emptyList<String>(), files.listed.filter { "Racer\\" in it || "App\\" in it || "site\\" in it })
  }

  @Test fun findsPlacesOnADriveOfAnyName() {
    assertEquals(listOf("Downloads" to listOf("a.mkv", "b.mkv")), look(FakeFiles("Downloads\\a.mkv", "Downloads\\b.mkv"), share = "Data").found())
    assertEquals(listOf("" to listOf("a.mkv")), look(FakeFiles("Old\\a.mkv"), share = "Movies").found())
  }

  @Test fun leavesOutAShareInsideAnother() {
    val drive = scan("Movies\\Old\\a.mkv", "Movies\\b.mkv")
    val inside = scan("Old\\a.mkv", "b.mkv", share = "Movies")
    assertEquals(listOf(drive), VideoScanner.withoutRepeats(listOf(inside, drive)))
    val more = scan("Old\\a.mkv", "c.mkv", share = "Movies")
    assertEquals(listOf(more, drive), VideoScanner.withoutRepeats(listOf(more, drive)))
    val elsewhere = drive.copy(share = "pc2:D", root = drive.root.copy(videos = drive.root.videos.map { it.copy(share = "pc2:D") }))
    assertEquals(2, VideoScanner.withoutRepeats(listOf(inside, elsewhere)).size)
  }

  @Test fun tellsEachPlaceAtOnce() {
    val told = mutableListOf<Drive>()
    val all = runBlocking { VideoScanner(FakeFiles("x.mkv", "Downloads\\a.mkv", "Movies\\b.txt"), Dispatchers.Unconfined).scan("D", onFound = told::add) }
    assertEquals(all, told)
  }

  @Test fun alwaysHasOneEvenWithoutVideos() = assertEquals(listOf("" to emptyList<String>()), look(FakeFiles("Downloads\\x.txt", "a.txt")).found())

  @Test fun keepsLookingBesideALockedFolder() {
    val files = object : RemoteFiles {
      override fun shareNames() = listOf("D")
      override fun list(share: String, path: String) = when (path) {
        "" -> listOf("Downloads", "Secret").map { RemoteEntry(it, true, 0, 1) }
        "Downloads" -> listOf(RemoteEntry("a.mkv", false, 1, 1))
        else -> throw IOException(SMBApiException(NtStatus.STATUS_ACCESS_DENIED.value, SMB2MessageCommandCode.SMB2_CREATE, null))
      }
    }
    assertEquals(listOf("Downloads" to listOf("a.mkv")), runBlocking { VideoScanner(files, Dispatchers.Unconfined).scan("D") }.found())
    val lost = object : RemoteFiles by files {
      override fun list(share: String, path: String) = if (path == "Secret") throw IOException("gone") else files.list(share, path)
    }
    assertThrows(IOException::class.java) { runBlocking { VideoScanner(lost, Dispatchers.Unconfined).scan("D") } }
  }

  @Test fun offersNoBroadFolderForDeleting() {
    listOf("", "Work", "Users", "Users\\me", "Users\\me\\Work").forEach { assertTrue(it, VideoScanner.isBroad("D", it)) }
    listOf("Work\\Show", "Downloads\\Show", "Users\\me\\Downloads\\Show").forEach { assertFalse(it, VideoScanner.isBroad("D", it)) }
    assertTrue(VideoScanner.isBroad("pc2:Users", "me"))
    // A drive can be shared under any name, and one folder of it as well.
    assertTrue(VideoScanner.isBroad("Data", "Downloads"))
    assertFalse(VideoScanner.isBroad("Movies", "Show"))
  }

  @Test fun choosesEachFolderOnce() {
    val one = PcPlace.add(emptyList(), "D\\Movies")
    assertEquals(one, PcPlace.add(one, "D\\movies\\Old"))
    assertEquals(listOf("D\\Movies", "D\\Movies 2"), PcPlace.add(one, "D\\Movies 2"))
    assertEquals(listOf("H", "D"), PcPlace.add(PcPlace.add(one, "H"), "D"))
    val pc = PcConfig("pc", folders = "D\\Movies|Media")
    assertEquals(listOf("D:\\Movies", "Media"), pc.places.map(PcPlace::label))
    assertEquals(listOf("D" to "Movies", "Media" to ""), pc.places.map { PcPlace.share(it) to PcPlace.path(it) })
    assertEquals(emptyList<String>(), PcConfig("pc").places)
  }

  @Test fun downloadsSharedDirectly() {
    assertEquals("a.mkv", scan("a.mkv", share = "Downloads").root.videos.single().path)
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
    ).root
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
    val root = look(files).single().root
    assertEquals(setOf("Downloads\\a.mkv", "Downloads\\Show\\1.mkv"), root.allVideos().map { it.path }.toSet())
    assertEquals(listOf("", "Downloads", "Downloads\\Show"), files.listed)
  }

  @Test fun leavesOutTypeScriptCode() {
    val files = FakeFiles(
      "Downloads\\project\\index.ts", "Downloads\\project\\types.d.mts", "Downloads\\Recording.ts", "Downloads\\clip.mp4",
      sizes = mapOf("Downloads\\project\\index.ts" to 999_999, "Downloads\\Recording.ts" to 1_000_000),
    )
    val root = look(files).single().root
    assertEquals(listOf("clip", "Recording"), root.videos.map { it.title.name })
    assertEquals(0, root.folders.size)
  }

  @Test fun neverReadsCodeLibraries() {
    val files = FakeFiles("Downloads\\project\\node_modules\\lib\\demo.mp4", "Downloads\\project\\intro.mp4")
    assertEquals(listOf("intro"), look(files).single().root.allVideos().map { it.title.name }.toList())
    assertEquals(listOf("", "Downloads", "Downloads\\project"), files.listed)
  }

  @Test fun ignoresHiddenDownloadsFolder() {
    assertEquals(0, look(FakeFiles("Downloads\\a.mkv", hidden = setOf("Downloads"))).single().root.videoCount)
  }

  @Test fun tidiesFolderNames() {
    val root = scan("Downloads\\Some.Show.S01.1080p.WEB\\1.mkv", "Downloads\\Some.Show.S01.1080p.WEB\\2.mkv").root
    assertEquals("Some Show S01", root.folders.single().name)
  }

  @Test fun onlyFoldersPlayOn() {
    val drive = scan("Downloads\\a.mkv", "Downloads\\b.mkv", "Downloads\\Show\\1.mkv", "Downloads\\Show\\2.mkv")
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
