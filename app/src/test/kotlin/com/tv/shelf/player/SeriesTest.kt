package com.tv.shelf.player

import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.smb.RemoteEntry
import com.tv.shelf.player.smb.RemoteFiles
import com.tv.shelf.player.smb.VideoScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SeriesTest {
  private fun state(vararg paths: String): LibraryState {
    val files = object : RemoteFiles {
      override fun shareNames() = listOf("D")
      override fun list(share: String, path: String) = paths.filter { it.startsWith(if (path.isEmpty()) "" else "$path\\") }
        .map { if (path.isEmpty()) it else it.removePrefix("$path\\") }.groupBy { it.substringBefore('\\') }
        .map { (name, rest) -> RemoteEntry(name, rest.any { '\\' in it }, 1, 1) }
    }
    return LibraryState(listOf(PcConfig("pc")), runBlocking { VideoScanner(files, Dispatchers.Unconfined).scan("D") })
  }
  private fun all(vararg paths: String) = AllInOne(state(*paths))
  private fun Series.list() = episodes.map { "S${it.season}E${it.number} ${it.video.title.quality}" }

  @Test fun gathersAShowFromAllItsFolders() {
    val all = all(
      "Downloads\\Alice S03\\Alice.S03E01-03.2160p\\Alice.in.Borderland.S03E02.2020.2160p.mkv",
      "Downloads\\Alice S03\\Alice.S03E01-03.2160p\\Alice.in.Borderland.S03E01.2020.2160p.mkv",
      "Downloads\\Alice S03\\Alice.S03E04-06.2160p\\Alice.in.Borderland.S03E04.2020.2160p.mkv",
      "Downloads\\Alice S03\\Alice.S03E04-06.2160p\\Alice.in.Borderland.S03E05.2020.2160p.mkv",
      "Downloads\\alice in borderland (2020) S01E10.mkv",
      "Downloads\\Film.2020.1080p.mkv",
      "Downloads\\Lessons\\1.mp4", "Downloads\\Lessons\\2.mp4",
    )
    val series = all.series.single()
    assertEquals("Alice in Borderland", series.name)
    assertEquals(listOf("S1E10 null", "S3E1 4K", "S3E2 4K", "S3E4 4K", "S3E5 4K"), series.list())
    // What is in a show is not repeated below it.
    assertEquals(listOf("Lessons"), all.folders.map { it.name })
    assertEquals(listOf("Film (2020)"), all.looseVideos.map { it.title.name })
  }

  @Test fun takesTheShowFromTheFolderWhenFilesDoNotSay() {
    val all = all(
      "Downloads\\The Wire\\Season 1\\S01E01.mkv", "Downloads\\The Wire\\Season 1\\S01E02.mkv",
      "Downloads\\The Wire\\Season 2\\2x01.mkv", "Downloads\\The Wire\\Season 2\\2x02.mkv",
      "Downloads\\Lost.S01.1080p\\S01E01.mkv", "Downloads\\Lost.S01.1080p\\S01E02.mkv", "Downloads\\Lost.S01.1080p\\Trailer.mkv",
    )
    assertEquals(listOf("Lost", "The Wire"), all.series.map { it.name })
    assertEquals(listOf("Trailer"), all.series[0].extras.map { it.title.name })
    assertEquals(setOf(1, 2), all.series[1].seasons.keys)
    assertEquals(0, all.folders.size)
  }

  @Test fun playsOnThroughTheShowInOneQuality() {
    val all = all(
      "Downloads\\a\\Show.S01E01.1080p.mkv", "Downloads\\a\\Show.S01E02.1080p.mkv",
      "Downloads\\b\\Show.S01E01.2160p.mkv", "Downloads\\b\\Show.S01E02.2160p.mkv", "Downloads\\b\\Show.S01E03.2160p.mkv",
    )
    val show = all.series.single()
    assertEquals(3, show.episodeCount)
    val start = show.episodes.first { it.video.title.quality == "1080p" }.video
    assertEquals(listOf("1080p", "1080p", "4K"), all.queueFor(start).map { it.title.quality })
    assertEquals(start, all.queueFor(start).first())
  }

  @Test fun namesAShowAfterTheChosenFolder() {
    val season = Folder("D", "TV\\Friends\\Season 1", "Season 1", emptyList(), listOf(1, 2).map { Video("D", "TV\\Friends\\Season 1\\S01E0$it.mkv", VideoTitle("S01E0$it", null), 1, 1) })
    fun find(path: String, name: String) = Series.find(listOf(Folder("D", path, name, listOf(season), emptyList())), emptySet()).map { it.name }
    assertEquals(listOf("Friends"), find("TV\\Friends", "Friends"))
    assertEquals(emptyList<String>(), find("Downloads", "Downloads"))
  }

  @Test fun startsAtTheEpisodeToWatchNext() {
    val show = all("Downloads\\Show.S01E01.mkv", "Downloads\\Show.S01E02.mkv", "Downloads\\Show.S02E01.mkv").series.single()
    val (one, two, three) = show.episodes.map { it.video }
    fun next(vararg progress: Pair<String, Progress>) = show.next { progress.toMap()[it.id] }
    assertEquals(one, next())
    assertEquals(two, next(one.id to Progress(99, 100, 1)))
    assertEquals(two, next(one.id to Progress(99, 100, 1), two.id to Progress(50_000, 100_000, 2)))
    assertEquals(three, next(two.id to Progress(99, 100, 2)))
  }
}
