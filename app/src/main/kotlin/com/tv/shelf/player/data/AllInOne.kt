package com.tv.shelf.player.data

import com.tv.shelf.player.gdrive.DriveTree

val Video.isOnGoogleDrive get() = share == DriveTree.SHARE
val Folder.isOnGoogleDrive get() = share == DriveTree.SHARE

/** All PCs and Google Drive as one collection. A video found on a PC and on Google Drive is shown once. */
class AllInOne(private val state: LibraryState) {
  private val copies: Map<String, Video>
  /** Every video once; the PC's copy stands for both. */
  val videos: List<Video>
  val series: List<Series>
  /** What is at the top of every source, folders first, without what [series] has. */
  val folders: List<Folder>
  val looseVideos: List<Video>

  init {
    val (drive, pc) = state.videos.partition { it.isOnGoogleDrive }
    val pairs = pair(pc, drive)
    copies = (pairs.map { (p, d) -> p.id to d } + pairs.map { (p, d) -> d.id to p }).toMap()
    val repeated = pairs.map { it.second.id }.toSet()
    videos = state.videos.filter { it.id !in repeated }
    series = Series.find(state.drives.map { it.root }, repeated)
    val inSeries = repeated + series.flatMap { it.videos }.map { it.id }
    folders = state.drives.flatMap { it.root.folders }
      .filterNot { folder -> folder.allVideos().all { it.id in inSeries } }
      .sortedWith(compareBy(NaturalOrder) { it.name })
    looseVideos = state.drives.flatMap { it.root.videos }
      .filter { it.id !in inSeries }
      .sortedWith(compareBy(NaturalOrder) { it.title.name })
  }

  /** The newest films for the slider, each title once. Lessons and clips rarely have a year in their name. */
  val featured: List<Video> by lazy {
    looseVideos.filter { it.title.isSpecific }.ifEmpty { looseVideos }
      .sortedByDescending { it.modifiedMillis }.distinctBy { it.title.name.lowercase() }.take(12)
  }

  /** Works out now what would otherwise be worked out when it is first needed. */
  fun prepare() {
    byId
    episodes
    loose
    showsByEpisode
    seriesByVideo
  }

  /** The videos somebody has begun and not finished, the last one first. There are few of them, and maybe thousands of others. */
  fun started(progress: Map<String, Progress>): List<Video> = progress.filterValues { it.isResumable }.keys
    .mapNotNull { id -> byId[id] ?: copies[id] }.distinctBy { it.id }
    .mapNotNull { video -> progress(video, progress)?.takeIf { it.isResumable }?.let { video to it } }
    .sortedByDescending { it.second.updatedAt }.map { it.first }
  private val byId by lazy { videos.associateBy { it.id } }

  /** What plays on after [video]: the whole show for an episode, otherwise the rest of its folder. */
  fun queueFor(video: Video): List<Video> {
    val shown = listOfNotNull(video.id, copyOf(video)?.id)
    val show = series.firstOrNull { s -> s.episodes.any { it.video.id in shown } } ?: return state.queueFor(video)
    val current = show.episodes.first { it.video.id in shown }.video
    return show.queueFor(current).map { if (it.id == current.id) video else playable(it) }
  }

  fun copyOf(video: Video): Video? = copies[video.id]

  fun isReachable(video: Video) = PcShare.pcId(playable(video).share) !in state.unreachable

  /** The copy to play: the PC's, unless the PC could not be reached. Whoever picks the one on Google Drive gets that. */
  fun playable(video: Video): Video = copyOf(video)?.takeIf { !video.isOnGoogleDrive && PcShare.pcId(video.share) in state.unreachable } ?: video

  /** Whether [video] stands for itself, and so has a page of its own, unlike an episode or a lesson in a folder. */
  fun isFilm(video: Video) = video.id !in episodes && (video.id in loose || video.title.isSpecific)
  private val episodes by lazy { series.flatMap { it.videos }.map { it.id }.toSet() }

  /** The show that [video] is an episode of. */
  fun showOf(video: Video): Series? = showsByEpisode[video.id]
  private val showsByEpisode by lazy { series.flatMap { show -> show.episodes.map { it.video.id to show } }.toMap() }
  /** The same, also for its extras. */
  fun seriesWith(video: Video): Series? = seriesByVideo[video.id]
  private val seriesByVideo by lazy { series.flatMap { show -> show.videos.map { it.id to show } }.toMap() }
  private val loose by lazy { looseVideos.map { it.id }.toSet() }

  fun source(video: Video) = when {
    copyOf(video) != null -> "${pcOf(listOfNotNull(video, copyOf(video)).first { !it.isOnGoogleDrive }.share)} + Drive"
    video.isOnGoogleDrive -> "Drive"
    else -> pcOf(video.share)
  }
  fun source(folder: Folder) = if (folder.isOnGoogleDrive) "Drive" else pcOf(folder.share)

  /** With a single PC its name would only be noise. */
  private fun pcOf(share: String) = if (state.pcs.size < 2) "PC" else state.pcs.firstOrNull { it.id == PcShare.pcId(share) }?.label ?: "PC"

  /** The most recent of the copies' progress, so either one continues where the other stopped. */
  fun progress(video: Video, all: Map<String, Progress>): Progress? =
    listOfNotNull(all[video.id], copyOf(video)?.let { all[it.id] }).maxByOrNull { it.updatedAt }

  /** Matches each video at most once. When it is not clear which belong together, all of them stay visible. */
  private fun pair(pc: List<Video>, drive: List<Video>): List<Pair<Video, Video>> {
    val pairs = mutableListOf<Pair<Video, Video>>()
    fun match(isCandidate: (Video) -> Boolean, key: (Video) -> Any) {
      val used = pairs.flatMap { (p, d) -> listOf(p.id, d.id) }.toSet()
      fun group(videos: List<Video>) = videos.filter { it.id !in used && isCandidate(it) }.groupBy(key)
      val onDrive = group(drive)
      group(pc).forEach { (k, p) ->
        val d = onDrive[k].orEmpty()
        if (p.size == 1 && d.size == 1 && isSimilarSize(p[0], d[0])) pairs += p[0] to d[0]
      }
    }
    match({ true }) { it.title.name.lowercase() to it.sizeBytes }
    match({ it.title.isSpecific }) { it.title.name.lowercase() to it.title.quality }
    return pairs
  }

  /** A trailer has the film's name too, but never nearly its size. */
  private fun isSimilarSize(a: Video, b: Video) = maxOf(a.sizeBytes, b.sizeBytes) <= minOf(a.sizeBytes, b.sizeBytes) * 4
}
