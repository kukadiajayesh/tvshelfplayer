package com.tv.shelf.player.account

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.tv.shelf.player.data.LibraryRepository
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.ProgressStore
import com.tv.shelf.player.data.changes
import com.tv.shelf.player.torrent.WatchLater
import java.util.UUID
import com.tv.shelf.player.ui.isTv
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.merge

/**
 * One kind of thing that follows the viewer's account. The app's own stores stay where everything is kept, also without an
 * account or the internet; a table only says how to read and change them. [memory] is for what was last the same in both places.
 */
abstract class Table(val name: String, protected val memory: SharedPreferences) {
  /** Emits whenever [read] may have something new. */
  abstract val changes: Flow<Any?>
  /** What this device has now. [there] is what the account has. Blocks. */
  abstract fun read(there: Map<String, Fields>): Map<String, Fields>
  /** Takes over what has changed in the account. Null stands for an entry to remove. Finished when it returns. */
  abstract suspend fun store(changes: Map<String, Fields?>, files: suspend (id: String) -> ByteArray?)
  /** Whether this version of the app understands the entry. Otherwise it is left alone. */
  abstract fun isValid(id: String, fields: Fields): Boolean
  open fun pick(here: Fields, there: Fields) = there

  /** Whether entries can have a file that goes along with them. */
  open val hasFiles = false
  /** Blocks. */
  open fun fileOf(id: String): ByteArray? = null
  /** The least time between two rounds, for what changes all the time. */
  open val restMs = 0L

  open var base: Map<String, Fields>
    get() = decodeEntries(memory.getString(name, null).orEmpty())
    set(value) = memory.edit { putString(name, encodeEntries(value)) }

  /** From now on nothing counts as removed, until both have agreed again. */
  fun forgetBase() = memory.edit { remove(name) }

  /** A viewer is there. Comes before anything else. */
  open fun enter(lock: PasswordLock?) {}

  /** Another viewer has signed in. What belongs to the one before must not end up in the new account. */
  open suspend fun leave() = forgetBase()
}

/** What can be chosen in the app. Where both have chosen already, the account wins. */
class SettingsTable(context: Context, memory: SharedPreferences) : Table("settings", memory) {
  private class Choice(val saved: SharedPreferences, val key: String, val isText: Boolean)

  private val choices: Map<String, Choice>
  private val files: List<SharedPreferences>

  init {
    fun open(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    val looks = open("looks")
    val player = open("player")
    val files = open("files")
    val tracks = open("tracks")
    this.files = listOf(looks, player, files, tracks)
    choices = mapOf(
      "material" to Choice(looks, "material", false),
      "liquid-glass" to Choice(looks, "liquid-glass", false),
      // Only among TVs, or among the rest: glass that is fine on a phone can make a TV slow.
      (if (context.isTv) "force-glass-tv" else "force-glass") to Choice(looks, "force-glass", false),
      "player" to Choice(player, "preferred", true),
      "audio" to Choice(tracks, "audio", true),
      "subtitles" to Choice(tracks, "text", true),
      "files-order" to Choice(files, "order", true),
      "files-down" to Choice(files, "down", false),
      "files-hidden" to Choice(files, "hidden", false),
      "files-tiles" to Choice(files, "tiles", false),
    )
  }

  override val changes: Flow<Any?> = merge(*files.map { it.changes() }.toTypedArray())

  /** Only what somebody has chosen. Everything else is as the app comes, and says nothing. */
  override fun read(there: Map<String, Fields>) = choices.mapNotNull { (id, choice) -> choice.saved.all[choice.key]?.let { id to mapOf("value" to it) } }.toMap()

  override suspend fun store(changes: Map<String, Fields?>, files: suspend (id: String) -> ByteArray?) = changes.forEach { (id, fields) ->
    val choice = choices.getValue(id)
    choice.saved.edit {
      when (val value = fields?.get("value")) {
        is String -> putString(choice.key, value)
        is Boolean -> putBoolean(choice.key, value)
        else -> remove(choice.key)
      }
    }
  }

  override fun isValid(id: String, fields: Fields) = choices[id]?.let { if (it.isText) fields["value"] is String else fields["value"] is Boolean } == true
}

/** The PCs, with their passwords encrypted. */
class PcsTable(private val library: LibraryRepository, memory: SharedPreferences) : Table("pcs", memory) {
  private val mutableIds = MutableStateFlow(decodeEntries(memory.getString(IDS, null).orEmpty())["ids"].orEmpty().mapValues { it.value.toString() })
  /** What the PCs are called in the account, by their id on this device. */
  val ids: MutableStateFlow<Map<String, String>> = mutableIds
  private fun keep(ids: Map<String, String>) {
    if (ids == mutableIds.value) return
    memory.edit { putString(IDS, encodeEntries(mapOf("ids" to ids))) }
    mutableIds.value = ids
  }

  @Volatile private var lock: PasswordLock? = null
  override fun enter(lock: PasswordLock?) {
    this.lock = lock
    if (memory.getBoolean(KNOWS_ALL, false)) return
    // An older version of the app may have seen folders and passwords there, but never had them itself. That does not mean that the viewer removed them.
    super.base = super.base.mapValues { (_, fields) -> fields - PASSWORD - FOLDERS }
    memory.edit { putBoolean(KNOWS_ALL, true) }
  }

  override val changes: Flow<Any?> = library.state.distinctUntilChangedBy { it.pcs }

  /** A password that is missing here was lost, and not removed. So it counts as never known, and comes back from the account. */
  override var base: Map<String, Fields>
    get() {
      val lost = library.state.value.pcs.filter { it.password.isEmpty() }.associateBy { ids.value[it.id] }
      return super.base.mapValues { (id, fields) -> lost[id]?.let { pc -> sharedPassword(pc, fields, lock, isHeldBack = false).let { if (it == null) fields - PASSWORD else fields } } ?: fields }
    }
    set(value) { super.base = value }

  override fun read(there: Map<String, Fields>): Map<String, Fields> {
    val pcs = library.state.value.pcs
    keep(sharedIds(pcs, ids.value, there.mapNotNull { (id, fields) -> pcOf(fields)?.let { id to it } }.toMap()))
    val before = base
    return pcs.associate { pc ->
      val id = ids.value.getValue(pc.id)
      // Somebody has removed it, and a password alone must not count as a change that brings it back.
      before[id]?.takeIf { id !in there && pcOf(it) == pcOf(pc.toFields()) }?.let { return@associate id to it }
      val password = sharedPassword(pc, there[id], lock, isHeldBack(pc))
      id to if (password == null) pc.toFields() else pc.toFields() + (PASSWORD to password)
    }
  }

  private fun isHeldBack(pc: PcConfig) = memory.getStringSet(HELD_BACK, null).orEmpty().let { it.isNotEmpty() && markOf(pc, memory.getString(SALT, "").orEmpty()) in it }

  /** The account wins, except with an old password where this device has one that works. */
  override fun pick(here: Fields, there: Fields): Fields {
    val mine = here[PASSWORD]
    val pc = pcOf(here)
    if (mine == null || pc == null || there[PASSWORD] == null || mine == there[PASSWORD] || pcOf(there)?.isSameAccount(pc) != true) return there
    val own = library.state.value.pcs.firstOrNull { it.isSameAccount(pc) && it.password.isNotEmpty() && !isHeldBack(it) } ?: return there
    return if (runCatching { library.pool(own.id).signIn() }.isSuccess) there + (PASSWORD to mine) else there
  }

  override suspend fun store(changes: Map<String, Fields?>, files: suspend (id: String) -> ByteArray?) {
    val here = library.state.value.pcs.associateBy { ids.value[it.id] }
    val removed = changes.filterValues { it == null }.keys.mapNotNull { here[it]?.id }.toSet()
    val found = changes.mapNotNull { (id, fields) -> fields?.let(::pcOf)?.let { pc -> id to pc.copy(password = (fields[PASSWORD] as? String)?.let { lock?.open(pc, it) }.orEmpty()) } }
    val changed = found.mapNotNull { (id, pc) -> here[id]?.let { old -> pc.copy(id = old.id, folders = if (FOLDERS in changes[id].orEmpty()) pc.folders else old.folders) } }
    val new = found.filter { (id, _) -> id !in here }
    val newIds = library.adopt(new.map { it.second }, changed, removed)
    keep(ids.value - removed + newIds.zip(new.map { it.first }))
  }

  override fun isValid(id: String, fields: Fields) = pcOf(fields) != null

  /** The PCs themselves stay: this device knows their passwords, and would only have to ask for them again. The next account does not get those. */
  override suspend fun leave() {
    super.leave()
    val salt = memory.getString(SALT, null) ?: UUID.randomUUID().toString()
    val marks = library.state.value.pcs.filter { it.password.isNotEmpty() }.map { markOf(it, salt) }
    memory.edit { putString(SALT, salt).putStringSet(HELD_BACK, memory.getStringSet(HELD_BACK, null).orEmpty() + marks) }
    keep(emptyMap())
  }

  private companion object {
    const val IDS = "pc-ids"
    const val HELD_BACK = "pc-passwords-held-back"
    const val SALT = "pc-passwords-salt"
    const val KNOWS_ALL = "pcs-know-folders"
  }
}

/** The torrents to watch later. A small torrent file goes along; a large one, and its entry, stays on the device. */
class LaterTable(private val later: WatchLater, memory: SharedPreferences) : Table("later", memory) {
  override val changes: Flow<Any?> = later.list

  override fun read(there: Map<String, Fields>) =
    later.list.value.filter { it.link != null || later.fileSize(it.id) in 1..MAX_FILE || it.id in there }.associate { it.id to it.toFields() }

  override suspend fun store(changes: Map<String, Fields?>, files: suspend (id: String) -> ByteArray?) {
    val found = changes.mapNotNull { (id, fields) -> fields?.let { torrentOf(id, it) } }
    // All of them first: an entry without its file would be of no use. One by one, for devices with little memory.
    found.filter { it.link == null && later.fileSize(it.id) == 0L }.forEach { torrent -> files(torrent.id)?.let { later.keepFile(torrent.id, it) } }
    later.adopt(found, changes.filterValues { it == null }.keys)
  }

  override fun isValid(id: String, fields: Fields) = torrentOf(id, fields) != null
  override fun pick(here: Fields, there: Fields) = pickTorrent(here, there)
  override val hasFiles = true
  override fun fileOf(id: String) = later.fileBytes(id)

  /** What was added since the last time stays, and goes to the new account. */
  override suspend fun leave() {
    val here = read(emptyMap())
    later.adopt(emptyList(), base.filter { (id, fields) -> here[id] == fields }.keys)
    super.leave()
  }

  private companion object {
    /** The database takes no more than 1 MiB for one entry, with everything around it. */
    const val MAX_FILE = 1_000_000L
  }
}

/** Where the viewer stopped in each video. Nothing is ever removed here, and the newest wins. */
class ProgressTable(private val progress: ProgressStore, private val pcs: PcsTable, memory: SharedPreferences) : Table("progress", memory) {
  override val changes: Flow<Any?> = combine(progress.all, pcs.ids) { all, ids -> all to ids }
  // The player saves every few seconds.
  override val restMs = 15_000L

  override fun read(there: Map<String, Fields>): Map<String, Fields> {
    val ids = pcs.ids.value
    return progress.all.value.mapNotNull { (id, at) -> sharedVideo(id, ids)?.let { progressId(it) to at.toFields(it) } }.toMap()
  }

  override suspend fun store(changes: Map<String, Fields?>, files: suspend (id: String) -> ByteArray?) {
    val ids = pcs.ids.value
    progress.adopt(changes.values.filterNotNull().mapNotNull { fields ->
      // Without its PC there is nobody to tell it to. It is still in the account when the PC comes.
      val id = localVideo(fields["video"].toString(), ids) ?: return@mapNotNull null
      progressOf(fields)?.let { id to it }
    }.toMap())
  }

  override fun isValid(id: String, fields: Fields) = progressOf(fields) != null
  override fun pick(here: Fields, there: Fields) = pickProgress(here, there, System.currentTimeMillis())

  /** Only how new the newest was: with nothing to remove, the rest would be of no use. */
  override var base: Map<String, Fields>
    get() = emptyMap()
    set(value) = memory.edit { putLong(name, (value.values.maxOfOrNull { it["updatedAt"] as Long } ?: 0).coerceAtMost(System.currentTimeMillis())) }

  override suspend fun leave() {
    progress.forget(until = memory.getLong(name, 0))
    super.leave()
  }
}
