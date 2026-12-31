package com.tv.shelf.player.movies

import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.LibraryState
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import java.text.Normalizer

class SearchResults(val series: List<Series>, val folders: List<Folder>, val videos: List<Video>) {
  val isEmpty get() = series.isEmpty() && folders.isEmpty() && videos.isEmpty()
}

object Search {
  private const val MAX_VIDEOS = 60
  private val marks = Regex("""\p{Mn}+""")
  private val gaps = Regex("""[^\p{L}\p{N}]+""")
  private val apostrophes = Regex("""['’`]""")

  /** Finds what has every word of [query] in its name, however it is spelled out: "vinci demon" finds "Da Vinci's Demons". */
  fun find(query: String, state: LibraryState, all: AllInOne, films: Films, movies: Map<String, MovieInfo>): SearchResults {
    val words = plain(query).split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return SearchResults(emptyList(), emptyList(), emptyList())
    fun matches(vararg names: String?): Boolean = plain(names.filterNotNull().joinToString(" ")).let { text -> words.all { it in text } }
    // Names that start with the query come first; otherwise the order stays.
    val start = words.joinToString(" ")
    fun <T> List<T>.best(name: (T) -> String) = sortedBy { if (plain(name(it)).startsWith(start)) 0 else 1 }
    fun name(video: Video) = movies[video.infoKey]?.displayTitle ?: video.title.name

    val series = all.series.filter { matches(it.name, movies[it.infoKey]?.title) }
    // The episodes of a show that is found already would only bury the rest.
    val covered = series.flatMap { it.videos }.map { it.id }.toSet()
    val videos = films.oneEach(all.videos.filter { it.id !in covered && matches(name(it), it.title.name) })
    fun Folder.andBelow(): Sequence<Folder> = sequenceOf(this) + folders.asSequence().flatMap { it.andBelow() }
    val folders = state.drives.asSequence().flatMap { it.downloads.folders }.flatMap { it.andBelow() }
      .filter { folder -> matches(folder.name) && folder.allVideos().any { it.id !in covered } }.toList()
    return SearchResults(series.best { it.name }, folders.best { it.name }, videos.best(::name).take(MAX_VIDEOS))
  }

  private fun plain(text: String) =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "").replace(apostrophes, "").lowercase().replace(gaps, " ").trim()
}
