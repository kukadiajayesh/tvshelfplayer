package com.tv.shelf.player.files

import com.hierynomus.mserref.NtStatus
import com.tv.shelf.player.smb.RemoteEntry
import com.tv.shelf.player.smb.apiStatus
import java.io.IOException
import java.io.InputStream

/** What to do where there is something with the same name already. Unless both are kept, folders become one. */
enum class Clash { KeepBoth, Replace, Skip }

/** Said to the viewer as it is. */
class NotPossible(message: String) : IOException(message)

/** Something to copy or move, with everything in it as it was when the viewer asked for it. */
class Load(val entry: Entry, val content: List<Load>) {
  val files: Int = if (entry.isFolder) content.sumOf { it.files } else 1
  val bytes: Long = if (entry.isFolder) content.sumOf { it.bytes } else entry.sizeBytes
}

/** How it went. What was left where it is, is counted by the reason. */
data class Carried(val files: Int = 0, val skipped: Int = 0, val links: Int = 0, val changed: Int = 0)

/**
 * Copies and moves files and folders between the drives of all PCs. A file only gets its name once all of it is there,
 * and only then does it replace another or disappear from where it was. So nothing is lost when it is interrupted.
 * [onFile] hears of each file before and [onBytes] of every piece of it. Both may throw to stop.
 */
class Carrier(private val disk: Disk, private val onFile: (String) -> Unit = {}, private val onBytes: (Long) -> Unit = {}) {
  /** Also of a carry that did not come to its end. */
  var result = Carried()
    private set
  /** Hears where something has moved to: the entry as it was, and its new share and path. */
  var onMoved: (Entry, String, String) -> Unit = { _, _, _ -> }

  /** Everything in [entry]. Links are not followed: what is behind them may be anywhere, even around [entry]. */
  fun load(entry: Entry): Load {
    onFile(entry.name)
    if (!entry.isFolder || entry.isLink) return Load(entry, emptyList())
    return Load(entry, disk.listAll(entry.share, entry.path).map { load(Entry.of(entry.share, entry.path, it)) })
  }

  /** Those of [entries] that would meet something with the same name in the folder. */
  fun clashes(entries: List<Entry>, toShare: String, toFolder: String): List<Entry> {
    val there = disk.listAll(toShare, toFolder).map { it.name.lowercase() }.toSet()
    return entries.filter { it.name.lowercase() in there && !it.isIn(toShare, toFolder) }
  }

  fun copy(loads: List<Load>, toShare: String, toFolder: String, clash: Clash): Carried = carry(loads, toShare, toFolder, clash, isMove = false)
  fun move(loads: List<Load>, toShare: String, toFolder: String, clash: Clash): Carried = carry(loads, toShare, toFolder, clash, isMove = true)

  private fun carry(loads: List<Load>, toShare: String, toFolder: String, clash: Clash, isMove: Boolean): Carried {
    result = Carried()
    loads.forEach { load ->
      val entry = load.entry
      if (entry.isFolder && entry.share == toShare && isWithin(entry.path, toFolder)) throw NotPossible("“${entry.name}” can't be put into itself.")
    }
    val there = names(toShare, toFolder)
    loads.forEach { one(it, toShare, toFolder, there, clash, isMove) }
    return result
  }

  /** What a folder holds, by its name in lower case. */
  private fun names(share: String, folder: String): MutableMap<String, Boolean> =
    disk.listAll(share, folder).associateTo(mutableMapOf()) { it.name.lowercase() to it.isDirectory }

  /** Returns whether all of it has left the place where it was, if it was to be moved. */
  private fun one(load: Load, toShare: String, toFolder: String, there: MutableMap<String, Boolean>, clash: Clash, isMove: Boolean): Boolean {
    val entry = load.entry
    val isHere = entry.isIn(toShare, toFolder)
    if (isHere && isMove) return false
    val isRename = isMove && entry.share == toShare
    if (entry.isLink && !isRename) {
      result = result.copy(links = result.links + 1)
      return false
    }
    onFile(entry.name)
    val old = there[entry.name.lowercase()]
    val isMerge = entry.isFolder && old == true && clash != Clash.KeepBoth && !isHere
    // A folder never takes the place of a file, nor a file that of a folder.
    val isReplaced = !entry.isFolder && old == false && clash == Clash.Replace && !isHere
    if (old != null && !isMerge && !isHere && clash == Clash.Skip) {
      result = result.copy(skipped = result.skipped + load.files)
      return false
    }
    val name = if (isMerge || isReplaced) entry.name else freeName(entry.name, entry.isFolder) { it.lowercase() in there }
    val to = childOf(toFolder, name)

    if (isRename && !isMerge) {
      disk.rename(entry.share, entry.path, to, replaces = isReplaced)
      there[name.lowercase()] = entry.isFolder
      onMoved(entry, toShare, to)
      onBytes(load.bytes)
      result = result.copy(files = result.files + maxOf(load.files, 1))
      return true
    }
    if (entry.isFolder) {
      if (!isMerge) disk.createFolder(toShare, to)
      there[name.lowercase()] = true
      val inside = if (isMerge) names(toShare, to) else mutableMapOf()
      // For a move on the same drive nobody has looked into the folder yet.
      val content = if (isRename && load.content.isEmpty()) disk.listAll(entry.share, entry.path).map { Load(Entry.of(entry.share, entry.path, it), emptyList()) } else load.content
      var isGone = true
      content.forEach { if (!one(it, toShare, to, inside, clash, isMove)) isGone = false }
      return isMove && isGone && removeFolder(entry)
    }

    copy(entry, toShare, to, isReplaced)
    there[name.lowercase()] = false
    result = result.copy(files = result.files + 1)
    if (!isMove) return false
    // Somebody may have written to it while it was on its way. Then it stays.
    val now = disk.find(entry.share, entry.path)
    if (now != null && !now.isStill(entry)) {
      result = result.copy(changed = result.changed + 1)
      return false
    }
    if (now != null) disk.deleteFile(entry.share, entry.path)
    onMoved(entry, toShare, to)
    return true
  }

  private fun copy(entry: Entry, toShare: String, to: String, isReplaced: Boolean) =
    arrive(entry.name, toShare, to, isReplaced) { half, count -> disk.copy(entry.share, entry.path, toShare, half, count) }

  /** Makes a new file from what is on this device. Returns the name it got. */
  fun receive(name: String, source: InputStream, toShare: String, toFolder: String): String {
    onFile(name)
    val there = names(toShare, toFolder)
    val free = freeName(name, isFolder = false) { it.lowercase() in there }
    arrive(name, toShare, childOf(toFolder, free), isReplaced = false) { half, count -> disk.create(toShare, half).use { pump(source, it, count) } }
    result = result.copy(files = result.files + 1)
    return free
  }

  /** Makes a new file with whatever [write] puts into it, which returns how much that is. Returns the name it got. */
  fun make(name: String, toShare: String, toFolder: String, write: (Target) -> Long): String {
    onFile(name)
    val there = names(toShare, toFolder)
    val free = freeName(name, isFolder = false) { it.lowercase() in there }
    arrive(name, toShare, childOf(toFolder, free), isReplaced = false) { half, count -> count(disk.create(toShare, half).use(write)) }
    result = result.copy(files = result.files + 1)
    return free
  }

  private fun arrive(name: String, toShare: String, to: String, isReplaced: Boolean, write: (half: String, count: (Long) -> Unit) -> Unit) {
    val half = "$to$HALF"
    // Left over from a time when the connection was lost.
    if (disk.find(toShare, half) != null) disk.deleteFile(toShare, half)
    try {
      var bytes = 0L
      write(half) {
        bytes += it
        onBytes(it)
      }
      val size = disk.find(toShare, half)?.sizeBytes
      if (size != bytes) throw NotPossible("“$name” did not arrive completely. Try again.")
      disk.rename(toShare, half, to, replaces = isReplaced)
    } catch (e: Throwable) {
      runCatching { disk.deleteFile(toShare, half) }
      throw e
    }
  }

  /** Whatever was added to it in the meantime stays, and the folder with it. */
  private fun removeFolder(entry: Entry): Boolean = try {
    disk.deleteEmptyFolder(entry.share, entry.path)
    true
  } catch (e: IOException) {
    if (e.apiStatus() != NtStatus.STATUS_DIRECTORY_NOT_EMPTY) throw e
    false
  }

  private fun Entry.isIn(share: String, folder: String) = this.share == share && samePath(this.folder, folder)
  private fun RemoteEntry.isStill(entry: Entry) = sizeBytes == entry.sizeBytes && modifiedMillis == entry.modifiedMillis

  companion object {
    /** At the end of the name of a file that is not complete yet. */
    const val HALF = ".tvshelf-part"
  }
}
