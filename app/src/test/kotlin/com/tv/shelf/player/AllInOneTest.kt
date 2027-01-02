package com.tv.shelf.player

import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.files.Kind
import com.tv.shelf.player.gdrive.DriveFile
import com.tv.shelf.player.gdrive.DriveTree
import org.junit.Assert.assertEquals
import org.junit.Test

class AllInOneTest {
  private fun file(name: String, parent: String = "root", size: Long = 1, type: String = "video/x-matroska") =
    DriveFile("id-$name", name, type, parent, size)
  private fun folder(name: String, parent: String = "root") = file(name, parent, 0, DriveTree.FOLDER_TYPE)
  private fun tree(vararg files: DriveFile) = DriveTree.build(files.toList(), "root").root

  private fun pc(vararg files: Pair<String, Long>) = Drive(
    "H",
    Folder("H", "Downloads", "Downloads", emptyList(), files.map { (name, size) -> Video("H", "Downloads\\$name", VideoTitle.parse(name), size, 0) }),
  )
  private fun all(pc: Drive?, drive: Folder, isPcReachable: Boolean = true) =
    AllInOne(LibraryState(listOf(PcConfig("pc")), listOfNotNull(pc, Drive(DriveTree.SHARE, drive)), unreachable = if (isPcReachable) emptySet() else setOf("")))

  @Test fun buildsFoldersFromGooglesFlatList() {
    val root = tree(
      folder("Show 10"), file("1.mkv", "id-Show 10"), file("2.mkv", "id-Show 10"),
      folder("Show 2"), file("3.mkv", "id-Show 2"), file("4.mkv", "id-Show 2"),
      folder("Film"), file("Film.2020.1080p.mkv", "id-Film"), file("English.srt", "id-Film", type = "text/plain"),
      folder(".hidden"), file("secret.mkv", "id-.hidden"), folder("inner", "id-.hidden"), file("secret2.mkv", "id-inner"),
      folder("Empty"), file("shared by someone.mkv", "elsewhere"), file("notes.txt", type = "text/plain"),
      file("raw.avi", type = "application/octet-stream"), file("setup.bin", type = "application/octet-stream"),
    )
    assertEquals(listOf("Show 2", "Show 10"), root.folders.map { it.name })
    assertEquals(listOf("Film (2020)", "raw"), root.videos.map { it.title.name })
    val subtitle = root.videos[0].subtitles.single()
    assertEquals("English", subtitle.label)
    assertEquals("id-English", DriveTree.fileId(subtitle.path))
  }

  @Test fun matchesSubtitlesOfNamesWithoutAnExtension() {
    val videos = tree(file("Show.S01E01"), file("Show.S01E02"), file("Show.S01E01.srt", type = "text/plain"), file("Show.S01E02.en.srt", type = "text/plain")).videos
    assertEquals(listOf(listOf("External"), listOf("en")), videos.map { v -> v.subtitles.map { it.label } })
  }

  @Test fun playsOnInsideADriveFolder() {
    val state = LibraryState(listOf(PcConfig("pc")), listOf(Drive(DriveTree.SHARE, tree(folder("Show"), file("1.mkv", "id-Show"), file("2.mkv", "id-Show"), file("a.mkv")))))
    assertEquals(2, state.queueFor(state.videos.first { it.title.name == "1" }).size)
    assertEquals(1, state.queueFor(state.videos.first { it.title.name == "a" }).size)
  }

  @Test fun showsAVideoInBothPlacesOnce() {
    val all = all(
      pc("Film.2020.1080p.mkv" to 10L, "Part 1.mkv" to 5L, "Home.mkv" to 7L),
      tree(file("Film.2020.1080p.x265.mkv", size = 9), file("Film.2020.2160p.mkv", size = 40), file("Part 1.mkv", size = 6), file("Home.mkv", size = 7)),
    )
    // Another quality or an unspecific name with another size is a different video.
    assertEquals(
      listOf("Film (2020) PC + Drive", "Film (2020) Drive", "Home PC + Drive", "Part 1 PC", "Part 1 Drive"),
      all.looseVideos.map { "${it.title.name} ${all.source(it)}" },
    )
  }

  @Test fun keepsDifferentShowsApart() {
    val all = all(
      pc("S01E01.mkv" to 10L, "S01E02.mkv" to 11L),
      tree(folder("The Wire"), file("S01E01.mkv", "id-The Wire", 12), file("S01E02.mkv", "id-The Wire", 13)),
    )
    assertEquals(listOf("The Wire"), all.series.map { it.name })
    assertEquals(2, all.looseVideos.size)
    assertEquals(4, all.videos.size)
  }

  @Test fun pairsPartsBySizeAndLeavesTrailersAlone() {
    val pc = pc("Film.2020.1080p.CD1.mkv" to 700L, "Film.2020.1080p.CD2.mkv" to 650L, "Other.2021.1080p.mkv" to 900L)
    val all = all(
      pc,
      tree(file("Film.2020.1080p.CD2.mkv", size = 650), file("Film.2020.1080p.CD1.mkv", size = 700), file("Other.2021.1080p.Trailer.mkv", size = 20)),
    )
    assertEquals(listOf(700L, 650L), pc.root.videos.take(2).map { all.copyOf(it)!!.sizeBytes })
    assertEquals(4, all.videos.size)
  }

  @Test fun asksForAMissingPassword() {
    assertEquals(true, PcConfig("pc", "harry").needsPassword)
    assertEquals(false, PcConfig("pc", "harry", "secret").needsPassword)
    // Without a username the PC is asked as a guest.
    assertEquals(false, PcConfig("pc").needsPassword)
  }

  @Test fun featuresTheNewestFilmsOnce() {
    fun video(name: String, modified: Long) = Video("H", "Downloads\\$name", VideoTitle.parse(name), 1, modified)
    val videos = listOf(video("Old.2020.1080p.mkv", 1), video("New.2024.1080p.mkv", 2), video("New.2024.2160p.mkv", 3), video("Lesson 1.mp4", 9))
    fun featured(videos: List<Video>) =
      AllInOne(LibraryState(listOf(PcConfig("pc")), listOf(Drive("H", Folder("H", "Downloads", "Downloads", emptyList(), videos))))).featured
    assertEquals(listOf("New (2024) 4K", "Old (2020) 1080p"), featured(videos).map { "${it.title.name} ${it.title.quality}" })
    assertEquals(listOf("Lesson 1"), featured(videos.takeLast(1)).map { it.title.name })
  }

  @Test fun showsWhereAFileIs() {
    fun path(share: String) = Video(share, "Downloads\\Film\\film.mkv", VideoTitle("Film", null), 1, 0).realPath
    assertEquals("H:\\Downloads\\Film\\film.mkv", path("h$"))
    assertEquals("Media\\Downloads\\Film\\film.mkv", path("Media"))
    assertEquals(null, path(DriveTree.SHARE))
  }

  @Test fun givesFilmsAPageButNotEpisodesAndLessons() {
    val lesson = Video("H", "Downloads\\Course\\1.mp4", VideoTitle.parse("1.mp4"), 1, 0)
    val course = Folder("H", "Downloads\\Course", "Course", emptyList(), listOf(lesson, lesson.copy(path = "Downloads\\Course\\Film (2020).mkv", title = VideoTitle.parse("Film (2020).mkv"))))
    val loose = listOf("Show.S01E01.mkv", "Clip.mp4").map { Video("H", "Downloads\\$it", VideoTitle.parse(it), 1, 0) }
    val all = AllInOne(LibraryState(listOf(PcConfig("pc")), listOf(Drive("H", Folder("H", "Downloads", "Downloads", listOf(course), loose)))))
    assertEquals(setOf("Film (2020)", "Clip"), all.videos.filter(all::isFilm).map { it.title.name }.toSet())
  }

  @Test fun fallsBackToDriveWhenThePcIsGone() {
    val files = tree(file("Film.2020.1080p.mkv", size = 9))
    val pc = pc("Film.2020.1080p.mkv" to 10L)
    val film = pc.root.videos.single()
    assertEquals("H", all(pc, files).playable(film).share)
    assertEquals(DriveTree.SHARE, all(pc, files, isPcReachable = false).playable(film).share)
  }

  @Test fun continuesFromEitherCopy() {
    val pc = pc("Film.2020.1080p.mkv" to 10L)
    val all = all(pc, tree(file("Film.2020.1080p.mkv", size = 9)))
    val film = pc.root.videos.single()
    val newer = Progress(60_000, 100_000, updatedAt = 2)
    assertEquals(newer, all.progress(film, mapOf(film.id to Progress(20_000, 100_000, 1), all.copyOf(film)!!.id to newer)))
  }

  @Test fun opensAFolderOfGoogleDrive() {
    val files = listOf(
      folder("Trip"), file("Film.2020.mkv"), file("Film.2020.en.srt", type = "application/x-subrip"), file("clip", type = "video/mp4"), file("song.mp3", type = "audio/mpeg"), file("odd.flac", type = "application/octet-stream"),
      file("a.jpg", type = "image/jpeg"), file("Plan", type = "application/vnd.google-apps.document"), file("x.zip", type = "application/zip"),
    )
    assertEquals(listOf(Kind.Folder, Kind.Video, Kind.Text, Kind.Video, Kind.Sound, Kind.Sound, Kind.Photo, Kind.Document, Kind.Archive), files.map { it.kind })
    val videos = DriveTree.videosIn(files)
    assertEquals(listOf("id-Film.2020.mkv", "id-clip").map { it.substringBefore('.') }, videos.map { DriveTree.fileId(it.path) })
    assertEquals(listOf(1, 0), videos.map { it.subtitles.size })
    assertEquals(listOf("song", "odd"), DriveTree.soundsIn(files).map { it.title.name })
  }

  @Test fun goesOnWithWhatWasStarted() {
    val files = (1..4).map { Video("H", "Downloads\\$it.mkv", VideoTitle("$it", null), 1, 1) }
    val all = AllInOne(LibraryState(listOf(PcConfig("pc")), listOf(Drive("H", Folder("H", "Downloads", "Downloads", emptyList(), files)))))
    val progress = mapOf(files[0].id to Progress(50_000, 100_000, 1), files[1].id to Progress(99_000, 100_000, 9), files[2].id to Progress(20_000, 100_000, 5), "H\\gone.mkv" to Progress(50_000, 100_000, 7))
    assertEquals(listOf(files[2], files[0]), all.started(progress))
  }
}
