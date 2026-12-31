package com.tv.shelf.player.data

/** A readable title and the quality tag, both taken from a file name. */
data class VideoTitle(val name: String, val quality: String?) {
  /** True when the name can only mean one film or episode, unlike "Part 1" or a bare "S01E01". */
  val isSpecific get() = specific.containsMatchIn(name)

  companion object {
    private val specific = Regex("""\((?:19|20)\d{2}\)$|\S\s+S\d{1,2}E\d{1,3}""")
    private val separators = Regex("[._\\s]+")
    private val bracketed = Regex("""\[[^\]]*]""")
    private val year = Regex("""^[(\[]?((?:19|20)\d{2})[)\]]?$""")
    private val episode = Regex("""^(?:s\d{1,2}e\d{1,3}(?:-?e\d{1,3})*|\d{1,2}x\d{2,3})$""", RegexOption.IGNORE_CASE)
    private val resolution = Regex("""(?<![a-z0-9])(2160p|4k|uhd|1440p|1080[pi]|720p|576p|480p)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
    // Words that only ever appear after the real title in downloaded file names.
    private val noise = Regex(
      """^[(\[]?(?:2160p|4k|uhd|1440p|1080[pi]|720p|576p|480p|blu-?ray|b[dr]rip|web-?(?:dl|rip)?|hdtv|hdrip|dvdrip|dvdscr|""" +
        """remux|[xh]-?26[45]|hevc|xvid|divx|aac.*|ddp?5.*|e?ac3|dts.*|truehd|atmos|10bit|8bit|hdr(?:10)?\+?|proper|repack|amzn|nf|dsnp)(?:-.*)?[)\]]?$""",
      RegexOption.IGNORE_CASE,
    )

    fun parse(fileName: String): VideoTitle {
      val base = fileName.substringBeforeLast('.')
      val quality = resolution.find(base)?.value?.lowercase()?.let { if (it == "2160p" || it == "uhd") "4K" else if (it == "4k") "4K" else it }
      val words = base.replace(bracketed, " ").trim().split(separators).filter { it.isNotEmpty() }

      val noiseAt = words.indexOfFirst { noise.matches(it) }.let { if (it <= 0) words.size else it }
      var kept = words.take(noiseAt)

      // "Show.S01E02.Episode.Name.1080p" keeps the episode name; a film is cut at its year.
      if (kept.none { episode.matches(it) }) {
        val yearAt = kept.indexOfLast { year.matches(it) }
        // Only a year followed by release noise is the release year; "Blade Runner 2049" is a title.
        if (yearAt > 0 && (noiseAt < words.size || words[yearAt].startsWith("("))) {
          kept = kept.take(yearAt) + "(${year.find(kept[yearAt])!!.groupValues[1]})"
        }
      }
      val name = kept.joinToString(" ") { if (episode.matches(it)) it.uppercase().replace('X', 'x') else it }
        .trim(' ', '-')
      return VideoTitle(name.ifEmpty { base }, quality)
    }
  }
}

/** Orders "Episode 2" before "Episode 10", ignoring case. */
object NaturalOrder : Comparator<String> {
  private val chunks = Regex("""\d+|\D+""")

  override fun compare(a: String, b: String): Int {
    val left = chunks.findAll(a.lowercase()).map { it.value }.toList()
    val right = chunks.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(left.size, right.size)) {
      val l = left[i]
      val r = right[i]
      val result = if (l[0].isDigit() && r[0].isDigit()) {
        val ln = l.trimStart('0')
        val rn = r.trimStart('0')
        if (ln.length != rn.length) ln.length - rn.length else ln.compareTo(rn)
      } else {
        l.compareTo(r)
      }
      if (result != 0) return result
    }
    return left.size - right.size
  }
}
