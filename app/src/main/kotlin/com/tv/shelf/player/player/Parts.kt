package com.tv.shelf.player.player

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlin.math.abs

/** A stretch of a video. */
data class Part(val startMs: Long, val endMs: Long) {
  val lengthMs get() = endMs - startMs
}

/** What hardly anybody wants to see again in every episode. */
data class Parts(
  val intro: Part? = null,
  /** From here on there is nothing more to see. */
  val creditsAt: Long? = null,
  val recap: Part? = null,
  /** Instead of [creditsAt], if the story goes on after them. */
  val credits: Part? = null,
) {
  companion object {
    /** Nothing else may follow, or it is the name of a scene: "End Credits", but not "End Game". */
    private const val MORE = """( (credits?|titles?|sequence|theme|song|starts?|begins?|rolls?))*\s*\d*"""
    private val opening = Regex("""^(intro|opening|op|main titles?|title (sequence|card)|theme( song)?)$MORE$""", RegexOption.IGNORE_CASE)
    private val before = Regex("""^(recap|previously|last time|the story so far)\b""", RegexOption.IGNORE_CASE)
    private val ending = Regex("""^(end|ending|closing|outro|ed|credits)$MORE$""", RegexOption.IGNORE_CASE)
    private val INTRO_MS = 10_000L..240_000L
    private val RECAP_MS = 10_000L..360_000L

    /** As the [chapters] of a file say, if they have names. Those of films and of many episodes only have numbers. */
    fun of(chapters: List<Pair<String, Part>>, durationMs: Long): Parts {
      if (durationMs <= 0) return Parts()
      // Where it is and how long it is tells it from a chapter that only happens to be called that.
      fun early(name: Regex, lengthMs: LongRange) = chapters.firstOrNull { (title, part) -> name.containsMatchIn(title.trim()) && part.startMs < durationMs * 0.4 && part.lengthMs in lengthMs }?.second
      val credits = chapters.firstOrNull { (name, part) -> ending.containsMatchIn(name.trim()) && part.startMs > durationMs * 0.7 }?.second
      // A short look at the next episode is no reason to stay.
      val isLast = credits != null && durationMs - credits.endMs <= 45_000
      return Parts(
        early(opening, INTRO_MS),
        credits?.startMs?.takeIf { isLast },
        early(before, RECAP_MS),
        credits?.takeIf { !isLast },
      )
    }

    /** Whether somebody who skipped [part] in one go may have skipped the intro. */
    fun looksLikeIntro(part: Part, durationMs: Long) = part.startMs < minOf(10 * 60_000L, durationMs * 3 / 10) && part.lengthMs in 25_000L..180_000L
    /** Whether somebody who goes on to the next episode with [leftMs] to go does so because of the credits. */
    fun looksLikeCredits(leftMs: Long, durationMs: Long) = leftMs in 10_000L..minOf(210_000L, durationMs / 8)
  }
}

/** What the viewer has skipped in each show, for files that do not say where the intro and the credits are. */
class PartMemory(private val prefs: SharedPreferences) {
  /** The intro only counts after it was skipped twice. Once could be anything. */
  fun of(show: String, durationMs: Long): Parts {
    val intro = prefs.getString("$INTRO$show", null)?.split(',')?.mapNotNull { it.toLongOrNull() }
    val credits = prefs.getLong("$CREDITS$show", 0)
    return Parts(
      if (intro?.size == 3 && intro[2] > 1) Part(intro[0], intro[1]) else null,
      if (credits > 0 && durationMs > credits) durationMs - credits else null,
    )
  }

  fun skippedIntro(show: String, part: Part) {
    val last = prefs.getString("$INTRO$show", null)?.split(',')?.mapNotNull { it.toLongOrNull() }
    val isSame = last?.size == 3 && abs(last[1] - last[0] - part.lengthMs) <= 20_000
    prefs.edit { putString("$INTRO$show", "${part.startMs},${part.endMs},${if (isSame) last[2] + 1 else 1}") }
  }

  fun skippedCredits(show: String, leftMs: Long) = prefs.edit { putLong("$CREDITS$show", leftMs) }
  fun forgetCredits(show: String) = prefs.edit { remove("$CREDITS$show") }

  private companion object {
    const val INTRO = "intro|"
    const val CREDITS = "credits|"
  }
}
