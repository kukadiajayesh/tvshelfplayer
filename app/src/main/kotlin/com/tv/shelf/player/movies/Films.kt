package com.tv.shelf.player.movies

import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.NaturalOrder
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video

/** Brings the copies of a film together: the same film in several qualities, on several drives or PCs. */
class Films(private val all: AllInOne, private val movies: Map<String, MovieInfo>) {
  private val copies: Map<String, List<Video>> by lazy { all.videos.groupBy(::key) }

  /** The same for all copies of a film, also for differently named ones once TMDB knows what they are. */
  fun key(video: Video): String {
    if (!all.isFilm(video)) return video.id
    val info = movies[video.infoKey]
    val afterYear = video.path.substringAfterLast('\\').split(year).last()
    val part = part.find(afterYear)?.groupValues?.get(1)
    return when {
      // Has the film's name, but is not the film.
      bonus.containsMatchIn(afterYear) -> video.id
      // Half a film each, so not copies of each other. The same halves in two qualities are.
      part != null -> "part $part|" + (info?.let { "${it.title.lowercase()}|${it.year}" } ?: video.infoKey)
      info != null -> "tmdb|${info.title.lowercase()}|${info.year}"
      // "Part 1" and the like may be anything.
      video.title.isSpecific -> video.infoKey
      else -> video.id
    }
  }

  /** All copies, the one to play first: started before untouched, reachable before not, then the best. */
  fun copiesOf(video: Video, progress: Map<String, Progress> = emptyMap()): List<Video> =
    copies[key(video)].orEmpty().ifEmpty { listOf(video) }.sortedWith(
      compareByDescending<Video> { copy -> all.progress(copy, progress)?.takeIf { it.isResumable }?.updatedAt ?: 0L }
        .thenBy { !all.isReachable(it) }
        .thenByDescending { it.sizeBytes }
    )

  /** How far the viewer is with the film, whichever copy that was. */
  fun progress(video: Video, progress: Map<String, Progress>): Progress? =
    copiesOf(video).mapNotNull { all.progress(it, progress) }
      // A short look into another copy says nothing about the film.
      .maxWithOrNull(compareBy<Progress> { it.isResumable || it.isWatched }.thenBy { it.updatedAt })

  /** [videos] with one entry for each film, where its first copy was. */
  fun oneEach(videos: List<Video>): List<Video> = videos.distinctBy(::key)

  /** [video] among all other films that can be played now, in the order of the list of movies, each in the copy to play. */
  fun around(video: Video, progress: Map<String, Progress> = emptyMap()): List<Video> {
    if (!all.isFilm(video)) return listOf(video)
    val own = key(video)
    // It may be in a folder of its own.
    return oneEach((all.looseVideos + video).distinctBy { it.id }.sortedWith(compareBy(NaturalOrder) { it.title.name }))
      .map { if (key(it) == own) video else all.playable(copiesOf(it, progress).first()) }
      .filter { it.id == video.id || all.isReachable(it) }
  }

  /** The [count] newest things: each film once, and a show as a whole, where its newest episode would be. */
  fun newest(count: Int): List<Any> =
    all.videos.sortedByDescending { it.modifiedMillis }.map { all.seriesWith(it) ?: it }
      .distinctBy { if (it is Series) it.id else key(it as Video) }.take(count)

  /** What Home shows of them. Worked out here already, where that does not hold up the drawing. */
  val recent: List<Any> by lazy { newest(15) }
  val featured: List<Video> by lazy { oneEach(all.featured) }
  val loose: List<Video> by lazy { oneEach(all.looseVideos) }
  fun prepare() = apply {
    copies
    recent
    featured
    loose
    all.prepare()
  }

  private companion object {
    val year = Regex("""(?:19|20)\d{2}""")
    val part = Regex("""(?:^|[^a-z])(?:cd|dis[ck]|part|pt)[ ._-]?(\d)(?!\d)""", RegexOption.IGNORE_CASE)
    val bonus = Regex("""(?:^|[^a-z])(?:trailer|teaser|featurettes?|extras?|deleted[ ._-]scenes?|behind[ ._-]the[ ._-]scenes|making[ ._-]of)(?![a-z])""", RegexOption.IGNORE_CASE)
  }
}
