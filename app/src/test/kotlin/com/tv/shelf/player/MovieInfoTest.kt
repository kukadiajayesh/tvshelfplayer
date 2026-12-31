package com.tv.shelf.player

import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.movies.CleanTitle
import com.tv.shelf.player.movies.Gemini
import com.tv.shelf.player.movies.MovieInfo
import com.tv.shelf.player.movies.Subject
import com.tv.shelf.player.movies.Subjects
import com.tv.shelf.player.movies.TitleStore
import com.tv.shelf.player.movies.Tmdb
import com.tv.shelf.player.movies.onlyFilm
import com.tv.shelf.player.ui.KeepInLowerHalf
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MovieInfoTest {
  private fun video(name: String, size: Long, folder: String = "Downloads") = Video("H", "$folder\\$name", VideoTitle.parse(name), size, 0)
  private val subjects = listOf(Subject("a", "The.Odyssey.2026.mkv", "The Odyssey", 2026, false), Subject("b", "x.mkv", "x", null, false))

  @Test fun onlyFilmsAndShowsLeaveTheTv() {
    val folders = listOf(
      Folder("H", "Downloads\\Photos", "Family Photos", emptyList(), listOf(video("Birthday.1080p.mp4", 900_000_000, "Downloads\\Photos"), video("Anna Wedding 2019 1080p.mp4", 900_000_000, "Downloads\\Photos"))),
      Folder("H", "Downloads\\Show", "Show", emptyList(), listOf(video("Show.2019.S01E01.mkv", 1), video("Show.S01E02.2019.mkv", 1))),
    )
    val loose = listOf(video("Film.2020.1080p.x265.mkv", 900_000_000), video("Film.2020.2160p.mkv", 9_000_000_000), video("Birthday (2021).mp4", 900_000_000), video("Undated.1080p.mkv", 900_000_000), video("Short.1080p.mkv", 5), video("Holiday.mp4", 900_000_000))
    val found = Subjects.of(AllInOne(LibraryState(listOf(PcConfig("pc")), listOf(Drive("H", Folder("H", "Downloads", "Downloads", folders, loose))))))
    assertEquals(setOf("Show", "Film", "Undated"), found.map { it.title }.toSet())
    // Only the file's own name, never the folders it is in.
    assertFalse(found.any { '\\' in it.name })
    assertEquals(2020, found.first { it.title == "Film" }.year)
    assertEquals("Show (2019)", found.first { it.isShow }.name)
  }

  @Test fun readsGeminisAnswer() {
    fun answer(text: String) = JSONObject().put("steps", JSONArray(listOf(
      JSONObject().put("type", "thought"),
      JSONObject().put("type", "model_output").put("content", JSONArray(listOf(JSONObject().put("type", "text").put("text", text)))),
    ))).toString()
    val items = """{"items":[{"id":0,"title":"The Odyssey","year":2026,"known":true},{"id":1,"title":"x","known":false},{"id":7,"title":"nobody asked","known":true}]}"""
    assertEquals(mapOf("a" to CleanTitle("The Odyssey", 2026), "b" to null), Gemini.parse(answer(items), subjects))
    assertThrows(IOException::class.java) { Gemini.parse(answer("Sorry, no"), subjects) }
    assertEquals(false, JSONObject(Gemini.request(subjects)).getBoolean("store"))
  }

  @Test fun asksGeminiAboutEachNameOnce() {
    val file = mutableMapOf<String, String>()
    val asked = mutableListOf<String>()
    fun titles(subjects: List<Subject>) = TitleStore(file::get, file::putAll).answers(subjects) { fresh ->
      asked += fresh.map { it.key }
      // Rejects b and forgets about c.
      fresh.filter { it.key != "c" }.associate { it.key to if (it.key == "b") null else CleanTitle("Clean ${it.key}", 2026) }
    }
    assertEquals(mapOf("a" to TitleStore.Answer(CleanTitle("Clean a", 2026), false), "b" to TitleStore.Answer(null, true)), titles(subjects))
    // Also not again about the one it did not know, nor after a restart.
    val more = subjects + Subject("c", "New.mkv", "New", null, false)
    assertEquals(TitleStore.Answer(null, false), titles(more)["c"])
    titles(more)
    assertEquals(listOf("a", "b", "c"), asked)
    // Nothing is remembered of a request that failed.
    val other = listOf(Subject("d", "Other.mkv", "Other", null, false))
    assertThrows(IOException::class.java) { TitleStore(file::get, file::putAll).answers(other) { throw IOException("offline") } }
    assertEquals(setOf("d"), titles(other).keys)
  }

  @Test fun recognisesAFolderWithOneFilm() {
    fun info(title: String) = MovieInfo(title, 2015, "", null, null, null)
    val movies = mapOf("film|phantom (2015)" to info("Phantom"), "film|other (2016)" to info("Other"))
    fun film(vararg names: String) = Folder("H", "Downloads\\x", "x", emptyList(), names.map { video(it, 1) }).onlyFilm(movies)?.title
    assertEquals("Phantom", film("Phantom.2015.1080p.mkv", "Phantom.2015.720p.mkv", "Trailer.mp4"))
    assertNull(film("Phantom.2015.1080p.mkv", "Other.2016.1080p.mkv"))
    assertNull(film("Lesson 1.mp4"))
  }

  @Test fun showsTheTopOfAShowAgain() {
    val spec = KeepInLowerHalf(below = 64f)
    // The first row under the header asks for more than there is above it, so the page is at its top.
    assertTrue(spec.calculateScrollDistance(257f, 110f, 540f) <= 0)
    // Back up from below, where it is in view already but the header is not.
    assertEquals(-180f, spec.calculateScrollDistance(90f, 110f, 540f))
    assertEquals(0f, spec.calculateScrollDistance(300f, 110f, 540f))
    assertEquals(180f, spec.calculateScrollDistance(450f, 110f, 540f))
  }

  @Test fun takesOnlySureMatches() {
    fun result(title: String, date: String, votes: Int = 100) =
      JSONObject().put("title", title).put("release_date", date).put("overview", "About").put("vote_average", 7.84).put("vote_count", votes).put("poster_path", "/p.jpg").put("backdrop_path", JSONObject.NULL)
    fun pick(title: String, year: Int?, vararg results: JSONObject) = Tmdb.pick(JSONObject().put("results", JSONArray(results.toList())).toString(), title, year, isShow = false)
    val dune = pick("Dune", 2021, result("Dune", "1984-12-14"), result("Dune: Part Two", "2024-02-27"), result("Dune", "2021-09-15"))!!
    assertEquals("Dune (2021)", dune.displayTitle)
    assertEquals("★ 7.8", dune.stars)
    assertNull(dune.backdrop)
    // A film can reach other countries a year later.
    assertEquals(2020, pick("Mr & Mrs. X", 2021, result("Mr. and Mrs. X", "2020-12-30"))!!.year)
    assertNull(pick("Dune", 2021, result("Dune", "1984-12-14")))
    assertNull(pick("Fall 2 Deadpoint", 2026, result("Fall", "2026-01-01")))
    assertNull(pick("New", null, result("New", "", votes = 1))!!.rating)
  }
}
