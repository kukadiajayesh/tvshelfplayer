package com.tv.shelf.player.movies

import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.driveLetter
import com.tv.shelf.player.data.isOnGoogleDrive
import java.util.Locale

/** What TMDB knows about a film or show. */
data class MovieInfo(
  val title: String,
  val year: Int?,
  val description: String,
  /** Out of ten. Null when hardly anybody has voted. */
  val rating: Double?,
  /** Upright, with the title on it. */
  val poster: String?,
  /** Wide, without text. */
  val backdrop: String?,
) {
  val displayTitle get() = if (year != null) "$title ($year)" else title
  val stars get() = rating?.let { "★ " + String.format(Locale.ROOT, "%.1f", it) }
}

/** Something to look up. [name] is all that leaves the TV. */
data class Subject(val key: String, val name: String, val title: String, val year: Int?, val isShow: Boolean)

/** The same for every copy of a film. */
val Video.infoKey get() = "film|${title.name.lowercase()}"
val Series.infoKey get() = "show|$key"

/** The film this folder is about: the only one known among its videos. */
fun Folder.onlyFilm(movies: Map<String, MovieInfo>): MovieInfo? =
  // Nobody has that much about one film, and looking at all of it takes a while.
  if (videoCount > 50) null else allVideos().mapNotNull { movies[it.infoKey] }.distinct().take(2).toList().singleOrNull()

object Subjects {
  private val yearAtEnd = Regex("""\s*\(((?:19|20)\d{2})\)$""")
  private val personal = Regex("""photo|camera|dcim|whatsapp|family|personal|private""", RegexOption.IGNORE_CASE)
  /** Where people keep what they filmed themselves. Without a year in its name nothing there counts as a film. */
  private val homely = setOf("videos", "video", "my videos", "desktop", "documents")
  private fun isHomely(video: Video) = if (video.directory.isEmpty()) driveLetter(video.share) != null else video.directory.substringAfterLast('\\').lowercase() in homely
  private const val FILM_BYTES = 300_000_000L

  /**
   * The shows, and the videos that look like released films: large, tagged with a quality, and either with a
   * year or loose in a folder such as Downloads. Lessons, clips and family videos are nobody else's business.
   */
  fun of(all: AllInOne): List<Subject> {
    val episodes = all.series.flatMap { it.videos }.map { it.id }.toSet()
    val loose = all.looseVideos.map { it.id }.toSet()
    val films = all.videos.filter {
      it.id !in episodes && it.title.quality != null && it.sizeBytes >= FILM_BYTES &&
        (yearAtEnd.containsMatchIn(it.title.name) || it.id in loose && !isHomely(it)) && !personal.containsMatchIn(it.directory)
    }
    return all.series.map { Subject(it.infoKey, if (it.year != null) "${it.name} (${it.year})" else it.name, it.name, it.year, isShow = true) } +
      films.distinctBy { it.infoKey }.map { film ->
        val year = yearAtEnd.find(film.title.name)?.groupValues?.get(1)?.toInt()
        // The file name says more than our reading of it. On Google Drive the path has ids instead.
        val name = if (film.isOnGoogleDrive) film.title.name else film.path.substringAfterLast('\\')
        Subject(film.infoKey, name, film.title.name.replace(yearAtEnd, ""), year, isShow = false)
      }
  }
}
