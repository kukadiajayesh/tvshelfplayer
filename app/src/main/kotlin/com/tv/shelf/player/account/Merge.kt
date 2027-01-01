package com.tv.shelf.player.account

import org.json.JSONException
import org.json.JSONObject

/** One entry as it is in the database: texts, whole numbers, and yes or no. */
typealias Fields = Map<String, Any>

/** What to do so that this device and the account have the same. Null stands for an entry that has to go. */
class Merged(
  /** What both have afterwards. */
  val all: Map<String, Fields>,
  val toStore: Map<String, Fields?>,
  val toSend: Map<String, Fields?>,
)

/**
 * Brings together what is [here], on this device, and what is [there], in the account. [base] is what both had the last
 * time they agreed: an entry that only one of them has was either added there or removed by the other, and only [base] can tell.
 * Without a [base] nothing counts as removed. [pick] decides when both have changed the same entry. Those in [unreadable]
 * are in the account in a way this app does not understand, and stay as they are in both places.
 */
fun merge(here: Map<String, Fields>, base: Map<String, Fields>, there: Map<String, Fields>, unreadable: Set<String> = emptySet(), pick: (here: Fields, there: Fields) -> Fields): Merged {
  val all = (there.keys + here.keys - unreadable).mapNotNull { id ->
    val mine = here[id]
    val theirs = there[id]
    val before = base[id]
    val result = when {
      mine == theirs -> mine
      before != null && mine == before -> theirs
      before != null && theirs == before -> mine
      // Changed by one and removed by the other, or new to one of them: better one too many than one lost.
      mine == null || theirs == null -> mine ?: theirs
      else -> pick(mine, theirs)
    }
    result?.let { id to it }
  }.toMap()
  fun missing(from: Map<String, Fields>) = (all.keys + from.keys - unreadable).filter { all[it] != from[it] }.associateWith { all[it] }
  return Merged(all + base.filterKeys { it in unreadable }, toStore = missing(here), toSend = missing(there))
}

internal fun encodeEntries(entries: Map<String, Fields>): String =
  JSONObject().apply { entries.forEach { (id, fields) -> put(id, JSONObject(fields)) } }.toString()

/** Empty if [text] cannot be read. Then nothing counts as removed, and no entry is lost. */
internal fun decodeEntries(text: String): Map<String, Fields> = try {
  val all = JSONObject(text.ifEmpty { "{}" })
  all.keys().asSequence().associateWith { id ->
    val fields = all.getJSONObject(id)
    // JSON does not tell small numbers from large ones, and the database has only large ones.
    fields.keys().asSequence().associateWith { name -> fields.get(name).let { if (it is Number) it.toLong() else it } }
  }
} catch (e: JSONException) {
  emptyMap()
}
