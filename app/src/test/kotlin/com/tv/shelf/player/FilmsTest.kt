package com.tv.shelf.player

import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.movies.Films
import com.tv.shelf.player.movies.MovieInfo
import com.tv.shelf.player.movies.Search
import com.tv.shelf.player.player.TrackTraits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmsTest {
  private fun video(name: String, size: Long = 1, share: String = "H", folder: String = "Downloads") = Video(share, "$folder\\$name", VideoTitle.parse(name), size, 0)
  private val big = video("Rogue.One.2016.2160p.mkv", 59)
  private val small = video("Rogue.One.A.Star.Wars.Story.2016.1080p.mkv", 44)
  private val away = video("Rogue.One.2016.2160p.mkv", 99, share = "pc2:H")
  private val demons = listOf("Da.Vincis.Demons.S01E01.The.Hanged.Man.mkv", "Da.Vincis.Demons.S01E02.The.Serpent.mkv").map { video(it) }
  private val lessons = Folder("H", "Downloads\\Course", "English Course", emptyList(), listOf(video("Lesson 1.mp4", folder = "Downloads\\Course"), video("Lesson 2.mp4", folder = "Downloads\\Course")))
  private val state = LibraryState(
    listOf(PcConfig("pc"), PcConfig("other", id = "pc2")),
    listOf(
      Drive("H", Folder("H", "Downloads", "Downloads", listOf(lessons), listOf(big, small, video("Amélie.2001.1080p.mkv")) + demons)),
      Drive("pc2:H", Folder("pc2:H", "Downloads", "Downloads", emptyList(), listOf(away))),
    ),
    unreachable = setOf("pc2"),
  )
  private val all = AllInOne(state)
  private val movies = listOf("film|rogue one (2016)", "film|rogue one a star wars story (2016)").associateWith { MovieInfo("Rogue One: A Star Wars Story", 2016, "", 7.5, null, null) }
  private val films = Films(all, movies)

  @Test fun showsOneCardForAllCopies() {
    assertEquals(listOf(big), films.oneEach(listOf(big, small, away)))
    // Without TMDB only equal names are surely the same film.
    assertEquals(listOf(big, small), Films(all, emptyMap()).oneEach(listOf(big, small, away)))
    // Lessons and episodes are never copies of each other.
    assertEquals(4, films.oneEach(lessons.videos + demons).size)
  }

  @Test fun goesFromFilmToFilm() {
    val amelie = video("Amélie.2001.1080p.mkv")
    // In the order of the list of movies, every film once, and without episodes and lessons.
    assertEquals(listOf(amelie, big), films.around(amelie))
    // The copy that plays stays, also if it is not the best one.
    assertEquals(listOf(amelie, small), films.around(small))
    // Of the others it is the one that was started.
    assertEquals(listOf(amelie, small), films.around(amelie, mapOf(small.id to Progress(60_000, 7_200_000, updatedAt = 1))))
    assertEquals(listOf(demons[0]), films.around(demons[0]))
    assertEquals(listOf(lessons.videos[0]), films.around(lessons.videos[0]))
  }

  @Test fun leavesOutFilmsThatCannotBePlayedNow() {
    val (here, there) = video("Dune.2021.mkv") to video("Heat.1995.mkv", share = "pc2:H")
    fun films(unreachable: Set<String>) = Films(AllInOne(LibraryState(
      listOf(PcConfig("pc"), PcConfig("other", id = "pc2")),
      listOf(here, there).map { Drive(it.share, Folder(it.share, "Downloads", "Downloads", emptyList(), listOf(it))) }, unreachable = unreachable,
    )), emptyMap())
    assertEquals(listOf(here, there), films(emptySet()).around(here))
    assertEquals(listOf(here), films(setOf("pc2")).around(here))
    assertEquals(listOf(here, there), films(setOf("pc2")).around(there))
  }

  @Test fun showsANewSeriesAsAWhole() {
    val files = listOf("Old.Film.2001.mkv", "Some.Show.S01E01.mkv", "Some.Show.S01E02.mkv", "Rogue.One.2016.2160p.mkv", "Some.Show.S01E03.mkv", "Rogue.One.2016.1080p.mkv")
      .mapIndexed { day, name -> video(name).copy(modifiedMillis = day.toLong()) }
    val all = AllInOne(LibraryState(listOf(PcConfig("pc")), listOf(Drive("H", Folder("H", "Downloads", "Downloads", emptyList(), files)))))
    // Where its newest episode would be, and once only.
    assertEquals(listOf(files[5], all.series.single(), files[0]), Films(all, emptyMap()).newest(15))
    assertEquals(2, Films(all, emptyMap()).newest(2).size)
  }

  @Test fun keepsTrailersAndHalvesApart() {
    val names = listOf(
      "Dune.2021.2160p.mkv", "Dune.2021.1080p.x265.mkv", "Dune.2021.Trailer.1080p.mkv",
      "Kill.Bill.2003.CD1.1080p.mkv", "Kill.Bill.2003.CD2.1080p.mkv", "Kill.Bill.2003.cd1.720p.mkv", "Potter.Part.2.2011.1080p.mkv", "Potter.Part.2.2011.720p.mkv",
    )
    val files = names.map { video(it) }
    val films = Films(AllInOne(LibraryState(listOf(PcConfig("pc")), listOf(Drive("H", Folder("H", "Downloads", "Downloads", emptyList(), files))))), emptyMap())
    assertEquals(listOf(0, 2, 3, 4, 6).map { files[it] }, films.oneEach(files))
  }

  @Test fun aShortLookDoesNotHideTheProgress() {
    val hour = Progress(3_600_000, 7_200_000, updatedAt = 1)
    assertEquals(hour, films.progress(big, mapOf(big.id to hour, small.id to Progress(5_000, 7_200_000, updatedAt = 9))))
    val watched = Progress(7_200_000, 7_200_000, updatedAt = 1)
    assertEquals(watched, films.progress(small, mapOf(big.id to watched, small.id to Progress(5_000, 7_200_000, updatedAt = 9))))
  }

  @Test fun offersTheStartedThenTheReachableThenTheBestCopy() {
    assertEquals(listOf(big, small, away), films.copiesOf(away))
    val progress = mapOf(small.id to Progress(60_000, 600_000, 5), big.id to Progress(599_000, 600_000, 3))
    assertEquals(small, films.copiesOf(big, progress).first())
    assertEquals(5, films.progress(big, progress)!!.updatedAt)
  }

  @Test fun searchesByAnyPartOfTheName() {
    fun find(query: String) = Search.find(query, state, all, films, movies)
    assertEquals(listOf("Da Vincis Demons"), find("vinci's DEMON").series.map { it.name })
    // The show stands for its episodes, unless one of them was meant.
    assertTrue(find("demons").videos.isEmpty())
    assertEquals(listOf(demons[1]), find("serpent").videos)
    assertEquals(1, find("star wars").videos.size)
    assertEquals(listOf("Amélie (2001)"), find("amelie").videos.map { it.title.name })
    assertEquals(listOf("English Course"), find("course").folders.map { it.name })
    assertTrue(find("  ").isEmpty)
    assertTrue(find("nothing like it").isEmpty)
  }

  @Test fun picksTheSameKindOfTrackAgain() {
    val english = TrackTraits("en", "English")
    val tracks = listOf(TrackTraits("it", null), TrackTraits("en", "Forced", isForced = true), TrackTraits("en-US", "SDH", isForDeaf = true), TrackTraits("en", null), TrackTraits(null, "External"))
    assertEquals(3, TrackTraits.closest(english, tracks))
    assertEquals(2, TrackTraits.closest(english.copy(isForDeaf = true), tracks))
    assertEquals(1, TrackTraits.closest(TrackTraits("en", null, isForced = true), tracks))
    assertNull(TrackTraits.closest(TrackTraits("ja", null), tracks))
    // A subtitle file has no language, but the same name next time.
    assertEquals(4, TrackTraits.closest(TrackTraits("und", "external"), tracks))
    assertEquals(english, TrackTraits.decode(english.encode()))
  }
}
