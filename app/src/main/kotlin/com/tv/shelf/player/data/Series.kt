package com.tv.shelf.player.data

import com.tv.shelf.player.smb.VideoScanner

/** Whether the name has something like `S01E02` in it. */
val Video.isEpisode get() = Series.tag.containsMatchIn(title.name)

/** What the episode itself is called, so what follows `S01E02` in the name. Many files do not say. */
val Video.episodeName: String?
  get() {
    val tag = Series.tag.find(title.name) ?: return null
    return title.name.substring(tag.range.last + 1).replace(Series.yearInName, " ").trim(' ', '-', '.').ifEmpty { null }
  }

/** One video of a show, with its place in it. */
data class Episode(val season: Int, val number: Int, val video: Video)

/** A show with everything found of it, whichever folders and drives that is spread over. */
data class Series(val key: String, val name: String, val episodes: List<Episode>, val extras: List<Video>, val year: Int? = null) {
  val id get() = "$ID_PREFIX$key"
  val seasons: Map<Int, List<Episode>> by lazy { episodes.groupBy { it.season }.toSortedMap() }
  /** An episode found twice, for example in two qualities, counts once. */
  val episodeCount: Int by lazy { episodes.distinctBy { it.season to it.number }.size }
  val videos: List<Video> get() = episodes.map { it.video } + extras

  /** The episode the viewer is in, or the one after the last they finished. */
  fun next(progress: (Video) -> Progress?): Video {
    val last = episodes.indices.filter { progress(episodes[it].video)?.let { p -> p.isResumable || p.isWatched } == true }
      .maxByOrNull { progress(episodes[it].video)!!.updatedAt } ?: return episodes.first().video
    val episode = episodes[last]
    if (progress(episode.video)?.isWatched != true) return episode.video
    return (episodes.firstOrNull { it.season == episode.season && it.number > episode.number }
      ?: episodes.firstOrNull { it.season > episode.season } ?: episode).video
  }

  /** All episodes in order, once each, starting nowhere in particular. Stays with the kind of file that is playing. */
  fun queueFor(video: Video): List<Video> = episodes.groupBy { it.season to it.number }.values.map { copies ->
    val videos = copies.map { it.video }
    videos.firstOrNull { it.id == video.id }
      ?: videos.firstOrNull { it.share == video.share && it.directory == video.directory }
      ?: videos.firstOrNull { it.title.quality == video.title.quality }
      ?: videos.first()
  }

  companion object {
    /** No folder id starts like this: a share name cannot contain a colon. */
    const val ID_PREFIX = "series:"
    internal val tag = Regex("""(?:^|\s)(?:S(\d{1,2})E(\d{1,3})|(\d{1,2})x(\d{2,3}))(?!\d)""")
    private val season = Regex("""(?:^|\s)(?:S\d{1,2}|Season \d{1,2})(?!\d).*$""", RegexOption.IGNORE_CASE)
    private val year = Regex("""\s*\(?(?:19|20)\d{2}\)?$""")
    /** The year of the show, right after the tag. */
    internal val yearInName = Regex("""^\s*\(?(?:19|20)\d{2}\)?(?=\s|$)""")

    /** "Ghosts 2019 S01E01" or "Ghosts S01E01 2019": it tells remakes apart. */
    private val yearNearTag = Regex("""(?:^|\s)\(?((?:19|20)\d{2})\)?\s+(?:S\d{1,2}E|\d{1,2}x\d)|(?:E|x)\d{1,3}\s+\(?((?:19|20)\d{2})\)?(?:\s|$)""")

    private class Found(val show: String, val season: Int, val number: Int, val video: Video)

    /** Finds the shows in [folders]. Videos in [ignored], by id, are left out. */
    fun find(folders: List<Folder>, ignored: Set<String>): List<Series> {
      val episodes = mutableListOf<Found>()
      val extras = mutableListOf<Pair<String, Video>>()
      fun visit(folder: Folder, inherited: String, isRoot: Boolean) {
        // "Show/Season 1/S01E01.mkv" has its name two folders up.
        val folderShow = if (isRoot && VideoScanner.isPlace(folder.share, folder.path)) "" else folder.name.replace(season, "").trim(' ', '-').ifEmpty { inherited }
        val videos = folder.videos.filter { it.id !in ignored }
        val (tagged, rest) = videos.map { it to tag.find(it.title.name) }.partition { it.second != null }
        val here = tagged.mapNotNull { (video, match) ->
          val (s, e, s2, e2) = match!!.destructured
          val show = video.title.name.take(match.range.first).trim(' ', '-').ifEmpty { folderShow }
          if (show.isEmpty()) null else Found(show, s.ifEmpty { s2 }.toInt(), e.ifEmpty { e2 }.toInt(), video)
        }
        episodes += here
        // Trailers and other clips next to the episodes of one show belong to it.
        if (!isRoot) here.map { it.show }.distinctBy(::keyOf).singleOrNull()?.let { show -> rest.forEach { extras += show to it.first } }
        folder.folders.forEach { visit(it, folderShow, isRoot = false) }
      }
      folders.forEach { visit(it, "", isRoot = true) }

      val extrasByShow = extras.groupBy({ keyOf(it.first) }, { it.second })
      return episodes.groupBy { keyOf(it.show) }.filterKeys { it.isNotEmpty() }.map { (key, found) ->
        Series(
          key = key,
          // Files spell a show in different ways; the usual one wins.
          name = found.groupingBy { it.show.replace(year, "").ifEmpty { it.show } }.eachCount().maxBy { it.value }.key,
          episodes = found.map { Episode(it.season, it.number, it.video) }
            .sortedWith(compareBy({ it.season }, { it.number }, { it.video.title.quality }, { it.video.id })),
          extras = extrasByShow[key].orEmpty().sortedWith(compareBy(NaturalOrder) { it.title.name }),
          year = found.mapNotNull { f -> yearNearTag.find(f.video.title.name)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toInt() }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key,
        )
      }.sortedWith(compareBy(NaturalOrder) { it.name })
    }

    private fun keyOf(show: String) = show.lowercase().replace(year, "").ifEmpty { show.lowercase() }.filter { it.isLetterOrDigit() }
  }
}
