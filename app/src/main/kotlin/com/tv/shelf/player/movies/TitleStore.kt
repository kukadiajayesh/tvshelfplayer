package com.tv.shelf.player.movies

import org.json.JSONException
import org.json.JSONObject

/** What Gemini made of each name, kept for good: the same name never has to be sent twice. */
class TitleStore(private val read: (String) -> String?, private val write: (Map<String, String>) -> Unit) {
  /** [title] is missing when Gemini had no answer, and [isRejected] when it is no film or show at all. */
  data class Answer(val title: CleanTitle?, val isRejected: Boolean)

  operator fun get(subject: Subject): Answer? = read(subject.name)?.let {
    try {
      val json = JSONObject(it)
      val title = if (json.has("title")) CleanTitle(json.getString("title"), json.optInt("year").takeIf { year -> year > 0 }) else null
      Answer(title, json.optBoolean("rejected"))
    } catch (_: JSONException) {
      null
    }
  }

  /** The answers for all [subjects] by key, asking [clean] only about names it has not seen before. */
  fun answers(subjects: List<Subject>, clean: (List<Subject>) -> Map<String, CleanTitle?>): Map<String, Answer> {
    val fresh = subjects.filter { this[it] == null }
    if (fresh.isNotEmpty()) {
      val answers = clean(fresh)
      write(fresh.associate { subject ->
        val json = JSONObject()
        val title = answers[subject.key]
        if (title != null) {
          json.put("title", title.title)
          if (title.year != null) json.put("year", title.year)
        }
        json.put("rejected", title == null && subject.key in answers)
        subject.name to json.toString()
      })
    }
    return subjects.mapNotNull { subject -> this[subject]?.let { subject.key to it } }.toMap()
  }
}
