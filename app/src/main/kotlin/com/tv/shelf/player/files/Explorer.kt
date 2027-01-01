package com.tv.shelf.player.files

import android.content.Context
import android.content.SharedPreferences
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.tv.shelf.player.data.LibraryRepository
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.ProgressStore
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.edit.Edit
import com.tv.shelf.player.edit.Editor
import com.tv.shelf.player.edit.Facts
import com.tv.shelf.player.edit.PcOutput
import com.tv.shelf.player.gdrive.GoogleDrive
import com.tv.shelf.player.photos.Gallery
import com.tv.shelf.player.player.VideoDataSource
import com.tv.shelf.player.smb.Doomed
import com.tv.shelf.player.smb.DoomedFile
import com.tv.shelf.player.smb.Eraser
import com.tv.shelf.player.smb.NotDeletable
import com.tv.shelf.player.smb.PartlyDeleted
import com.tv.shelf.player.torrent.TorrentSource
import com.tv.shelf.player.torrent.Torrents
import com.tv.shelf.player.ui.formatSize
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** What is in a folder, or else why that cannot be said. */
class Listing(val entries: List<Entry>, val problem: String? = null)

/** A PC with its drives. Without either it is still being asked. */
class Place(val pc: PcConfig, val drives: List<DriveRoom>? = null, val problem: String? = null)
class DriveRoom(val drive: Entry, val room: Room?)

/** What the viewer has taken from one folder to put it into another. */
class Held(val entries: List<Entry>, val isMove: Boolean)

enum class Task(val doing: String, val done: String) {
  Copy("Copying", "copied"), Move("Moving", "moved"), Delete("Deleting", "deleted"), Save("Saving", "saved"), Send("Sending", "sent"), Open("Getting", "ready"),
  Convert("Converting", "converted"), Sound("Taking the sound out", "made"), Split("Splitting", "made"), Join("Joining", "made"), Clean("Removing noise", "made")
}

/** Something that takes a while. It goes on when the viewer looks at something else. [end] says how it went once it is over. */
data class Work(
  val task: Task, val files: Int = 0, val filesDone: Int = 0, val bytes: Long = 0, val bytesDone: Long = 0, val current: String = "",
  /** How much of the current file is done, for what is not counted in bytes. */
  val share: Float? = null,
  val isStopping: Boolean = false, val end: String? = null, val isProblem: Boolean = false,
) {
  /** Null while nobody knows yet how much there is to do. */
  val fraction: Float? get() = if (share != null) ((filesDone + share) / maxOf(files, 1)).coerceIn(0f, 1f) else if (bytes > 0) (bytesDone.toFloat() / bytes).coerceIn(0f, 1f) else if (files > 0) (filesDone.toFloat() / files).coerceIn(0f, 1f) else null
}

/** The beginning of a text file, or all of it. */
class TextFile(val text: String, val isCut: Boolean)

/** Everything the file explorer can do. One thing at a time is copied, moved, deleted or saved. */
class Explorer(private val context: Context, private val library: LibraryRepository, private val progress: ProgressStore, private val gallery: Gallery, private val drive: GoogleDrive, private val torrents: Torrents, private val scope: CoroutineScope) {
  private val disk: Disk = Disks(library::pool)
  private val device = DeviceFiles(context)
  private val editor by lazy { Editor(context, VideoDataSource.Factory(library::open, drive, torrents)) }
  private val saved = context.getSharedPreferences("files", Context.MODE_PRIVATE)

  // How the viewer wants to see the folders.
  private val savedOrder get() = Order.entries.firstOrNull { it.name == saved.getString("order", null) } ?: Order.Name
  private var orderNow by mutableStateOf(savedOrder)
  private var isDownNow by mutableStateOf(saved.getBoolean("down", false))
  private var hiddenNow by mutableStateOf(saved.getBoolean("hidden", false))
  private var tilesNow by mutableStateOf(saved.getBoolean("tiles", false))
  /** The viewer may also have chosen on another device. Android forgets a listener that nobody keeps. */
  private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
    orderNow = savedOrder
    isDownNow = saved.getBoolean("down", false)
    hiddenNow = saved.getBoolean("hidden", false)
    tilesNow = saved.getBoolean("tiles", false)
  }.also(saved::registerOnSharedPreferenceChangeListener)
  val order get() = orderNow
  val isDown get() = isDownNow
  var showsHidden: Boolean
    get() = hiddenNow
    set(value) {
      hiddenNow = value
      saved.edit { putBoolean("hidden", value) }
    }
  var isTiles: Boolean
    get() = tilesNow
    set(value) {
      tilesNow = value
      saved.edit { putBoolean("tiles", value) }
    }
  /** Choosing the same once more turns it around. What is new or large is what most look for. */
  fun sortBy(order: Order) {
    isDownNow = if (order == orderNow) !isDownNow else order == Order.Date || order == Order.Size
    orderNow = order
    saved.edit { putString("order", order.name).putBoolean("down", isDownNow) }
  }

  private val mutablePlaces = MutableStateFlow(emptyList<Place>())
  val places: StateFlow<List<Place>> = mutablePlaces
  private var asking: Job? = null

  /** Asks all PCs for their drives. What is known of them stays until they answer. */
  fun findPlaces(isFresh: Boolean = false) {
    asking?.cancel()
    val sources = library.sources(isFresh)
    mutablePlaces.update { old -> library.state.value.pcs.map { pc -> old.firstOrNull { it.pc == pc && it.problem == null } ?: Place(pc) } }
    fun show(place: Place) = mutablePlaces.update { all -> all.map { if (it.pc.id == place.pc.id) place else it } }
    asking = scope.launch {
      sources.forEach { (pc, files) ->
        launch {
          if (pc.needsPassword) return@launch show(Place(pc, problem = "Open Settings and enter the password for ${pc.username}."))
          val place = try {
            val drives = runInterruptible(Dispatchers.IO) { files.shareNames().map { share -> DriveRoom(Entry.drive(share), runCatching { disk.room(share) }.getOrNull()) } }
            Place(pc, drives)
          } catch (e: IOException) {
            Place(pc, problem = library.explain(e, pc))
          }
          ensureActive()
          show(place)
        }
      }
    }
  }

  /** What was in the folders when somebody last looked, so that going back does not take time. */
  private val listings = ConcurrentHashMap<String, List<Entry>>()
  fun known(folder: Entry): Listing? = listings[folder.id]?.let { Listing(it) }
  /** Goes up whenever something has changed on a PC. */
  private val mutableChanges = MutableStateFlow(0)
  val changes: StateFlow<Int> = mutableChanges

  suspend fun list(folder: Entry): Listing = try {
    val entries = runInterruptible(Dispatchers.IO) { disk.browse(folder.share, folder.path) }.map { Entry.of(folder.share, folder.path, it) }
    if (listings.size > MOST_LISTINGS) listings.clear()
    listings[folder.id] = entries
    Listing(entries)
  } catch (e: IOException) {
    currentCoroutineContext().ensureActive()
    listings.remove(folder.id)
    Listing(emptyList(), why(e, folder.share))
  }

  private fun why(e: IOException, share: String) = explain(e, library.labelOf(share))

  /** Looks for [word] in the names of everything in [folder], the nearest first. Hands over all it has whenever there is more. */
  suspend fun search(folder: Entry, word: String, onFound: (List<Entry>) -> Unit): String? {
    val found = mutableListOf<Entry>()
    val words = word.trim().lowercase().split(' ').filter { it.isNotEmpty() }
    var next = listOf(folder)
    var refused = 0
    while (next.isNotEmpty()) {
      val further = mutableListOf<Entry>()
      for (place in next) {
        val entries = try {
          runInterruptible(Dispatchers.IO) { disk.browse(place.share, place.path) }.map { Entry.of(place.share, place.path, it) }
        } catch (e: IOException) {
          currentCoroutineContext().ensureActive()
          // One locked folder must not hide the rest. A PC that is gone answers nothing at all.
          if (!library.isRefusal(e)) return why(e, folder.share)
          refused++
          continue
        }.filter { showsHidden || !it.isHidden }
        val matches = entries.filter { entry -> entry.name.lowercase().let { name -> words.all { it in name } } }
        if (matches.isNotEmpty()) {
          found += matches
          onFound(found.toList())
          if (found.size >= MOST_FOUND) return "There are more than ${found.size}. Type more of the name."
        }
        further += entries.filter { it.isFolder && !it.isLink }
      }
      next = further
    }
    return if (refused == 0) null else if (refused == 1) "1 folder did not let the app in." else "$refused folders did not let the app in."
  }

  /** What the player can go on with. It knows the videos in Downloads by itself, but not the others. */
  @Volatile private var playing = emptyList<Video>()
  fun offer(videos: List<Video>) { playing = videos }
  fun queueWith(id: String): List<Video> = playing.takeIf { all -> all.any { it.id == id } }.orEmpty()

  /** As much of a text file as anybody would read on a TV. */
  suspend fun text(entry: Entry): Result<TextFile> = attempt(entry.share) {
    disk.read(entry.share, entry.path).use { source ->
      val bytes = ByteArray(MOST_TEXT)
      var count = 0
      while (count < bytes.size) count += source.read(bytes, count, bytes.size - count).also { if (it < 0) return@use TextFile(decodeText(bytes.copyOf(count)), false) }
      // Exactly as long as that would be a rare coincidence.
      TextFile(decodeText(bytes, isCut = true), true)
    }
  }

  suspend fun torrent(entry: Entry): Result<TorrentSource> = attempt(entry.share) {
    if (entry.sizeBytes > TorrentSource.MAX_FILE) throw NotPossible("This is not a torrent file.")
    TorrentSource.ofFile(entry.name, disk.read(entry.share, entry.path).use { it.readBytes() })
  }

  /** Counts everything in [entries], for whoever wants to know how large a folder is. */
  suspend fun count(entries: List<Entry>): Result<Pair<Int, Long>> = attempt(entries.first().share) {
    val loads = Carrier(disk, onFile = { if (Thread.interrupted()) throw InterruptedException() }).run { entries.map(::load) }
    loads.sumOf { it.files } to loads.sumOf { it.bytes }
  }

  private suspend fun <T> attempt(share: String, block: () -> T): Result<T> = try {
    Result.success(runInterruptible(Dispatchers.IO, block))
  } catch (e: IOException) {
    currentCoroutineContext().ensureActive()
    Result.failure(NotPossible(why(e, share)))
  }

  /** Returns what went wrong, or null. Goes on when the caller is cancelled. */
  suspend fun createFolder(parent: Entry, name: String): String? = change(parent.share) {
    whyNotName(name)?.let { throw NotPossible(it) }
    disk.createFolder(parent.share, childOf(parent.path, name))
    parent.path
  }

  suspend fun rename(entry: Entry, name: String): String? = change(entry.share) {
    whyNotName(name)?.let { throw NotPossible(it) }
    if (entry.isProtected) throw NotPossible(PROTECTED)
    val to = childOf(entry.folder, name)
    disk.rename(entry.share, entry.path, to)
    follow(entry, entry.share, to)
    entry.path
  }

  private suspend fun change(share: String, block: () -> String): String? = scope.async {
    try {
      val path = withContext(Dispatchers.IO) { block() }
      changed(listOf(share to path))
      null
    } catch (e: IOException) {
      why(e, share)
    }
  }.await()

  /** Whoever has begun to watch something goes on there after it was moved. */
  private fun follow(from: Entry, toShare: String, to: String) {
    val target = "$toShare\\$to"
    if (!from.isFolder) progress.carryOver(from.id, target)
    else progress.all.value.keys.filter { it.startsWith("${from.id}\\") }.forEach { progress.carryOver(it, target + it.removePrefix(from.id)) }
  }

  /** Has everybody look again at these places, each a share and a path. */
  private fun changed(places: List<Pair<String, String>>) {
    listings.clear()
    mutableChanges.update { it + 1 }
    gallery.forget()
    val isInLibrary = places.any { (share, path) -> library.state.value.drives.any { it.share == share && (isWithin(it.downloads.path, path) || isWithin(path, it.downloads.path)) } }
    if (isInLibrary) library.refresh()
  }

  private val mutableHeld = MutableStateFlow<Held?>(null)
  val held: StateFlow<Held?> = mutableHeld
  /** Returns why [entries] cannot be taken, or null. */
  fun hold(entries: List<Entry>, isMove: Boolean): String? {
    if (isMove && entries.any { it.isProtected }) return PROTECTED
    mutableHeld.value = Held(entries, isMove)
    return null
  }
  fun letGo() { mutableHeld.value = null }

  private val mutableWork = MutableStateFlow<Work?>(null)
  val work: StateFlow<Work?> = mutableWork
  private var job: Job? = null
  val isBusy get() = mutableWork.value.let { it != null && it.end == null }
  /** To open in another app, once it has arrived. Whoever takes it sets this back to null. */
  val toOpen = MutableStateFlow<Intent?>(null)

  /** Runs [block], which returns how it went, and hears of [Tally.places] afterwards. */
  private fun start(task: Task, share: String, block: Tally.() -> String) {
    if (isBusy) return
    mutableWork.value = Work(task)
    job = scope.launch {
      val tally = Tally { ensureActive() }
      val (text, isProblem) = try {
        withContext(Dispatchers.IO) { tally.block() } to false
      } catch (_: CancellationException) {
        "Stopped.${tally.soFar()}" to true
      } catch (e: PartlyDeleted) {
        why(e.cause as IOException, share) + tally.soFar() to true
      } catch (e: IOException) {
        why(e, share) + tally.soFar() to true
      } catch (e: SecurityException) {
        Log.w("Explorer", e)
        "This device does not allow that." to true
      } catch (e: RuntimeException) {
        // From a library that did not expect this. The viewer must not wait forever for it.
        Log.w("Explorer", e)
        "That did not work.${tally.soFar()}" to true
      }
      changed(tally.places)
      mutableWork.update { it?.copy(end = text, isProblem = isProblem) }
    }
    // Android would soon pause an app that is out of sight.
    runCatching { context.startService(Intent(context, WorkService::class.java)) }
  }

  fun stop() {
    mutableWork.update { if (it != null && it.end == null) it.copy(isStopping = true) else it }
    job?.cancel()
  }
  /** Once the viewer has seen how it went. */
  fun dismiss() = mutableWork.update { if (it?.end != null) null else it }

  /** Tells the viewer how far it is. */
  private inner class Tally(val check: () -> Unit) {
    val places = mutableListOf<Pair<String, String>>()
    fun total(files: Int, bytes: Long) = mutableWork.update { it?.copy(files = files, bytes = bytes) }
    fun file(name: String) {
      check()
      mutableWork.update { it?.copy(current = name) }
    }
    fun bytes(count: Long) {
      check()
      mutableWork.update { it?.copy(bytesDone = it.bytesDone + count) }
    }
    fun fileDone() = mutableWork.update { it?.copy(filesDone = it.filesDone + 1, share = if (it.share == null) null else 0f) }
    fun share(done: Float?) {
      check()
      if (done != null) mutableWork.update { it?.copy(share = done) }
    }
    fun soFar() = mutableWork.value?.let { if (it.filesDone == 0) "" else " ${fileCount(it.filesDone)} ${if (it.filesDone == 1) "was" else "were"} ${it.task.done} before that." }.orEmpty()
  }

  /** Those of the held ones whose names are taken in [folder]. */
  suspend fun clashes(held: Held, folder: Entry): Result<List<Entry>> = attempt(folder.share) { Carrier(disk).clashes(held.entries, folder.share, folder.path) }

  /** Puts what is held into [folder]. */
  fun put(held: Held, folder: Entry, clash: Clash) {
    if (isBusy) return
    letGo()
    start(if (held.isMove) Task.Move else Task.Copy, held.entries.first().share) {
      if (folder.path.isNotEmpty() && folder.isProtected) throw NotPossible(PROTECTED)
      var last = 0
      lateinit var carrier: Carrier
      // One file is done when the next one begins.
      carrier = Carrier(disk, onFile = { name ->
        file(name)
        while (last < carrier.result.files) { last++; fileDone() }
      }, onBytes = ::bytes)
      carrier.onMoved = ::follow
      // On the same drive it only gets another name, however much is in it.
      val isQuick = held.isMove && held.entries.all { it.share == folder.share }
      val loads = if (isQuick) held.entries.map { Load(it, emptyList()) } else held.entries.map(carrier::load)
      if (isQuick) total(held.entries.size, 0) else {
        val bytes = loads.sumOf { it.bytes }
        total(loads.sumOf { it.files }, bytes)
        val free = disk.room(folder.share).freeBytes
        if (bytes > free) throw NotPossible("There is not enough room on ${driveName(folder.share)}: it needs ${formatSize(bytes)}, and ${formatSize(free)} are free.")
      }
      places += folder.share to folder.path
      if (held.isMove) places += held.entries.map { it.share to it.path }
      val how = if (held.isMove) carrier.move(loads, folder.share, folder.path, clash) else carrier.copy(loads, folder.share, folder.path, clash)
      report(how, if (isQuick) held.entries else emptyList(), held.isMove)
    }
  }

  private fun report(how: Carried, moved: List<Entry>, isMove: Boolean) = listOfNotNull(
    if (how.files == 0 && how.skipped > 0) "Nothing was ${if (isMove) "moved" else "copied"}." else "${if (moved.size == how.files && moved.isNotEmpty()) describe(moved) else fileCount(how.files)} ${if (isMove) "moved" else "copied"}.",
    "${fileCount(how.skipped)} skipped, because ${if (how.skipped == 1) "it was" else "they were"} there already.".takeIf { how.skipped > 0 },
    "Links to other places were left out.".takeIf { how.links > 0 },
    "${fileCount(how.changed)} changed on the way and also stayed where ${if (how.changed == 1) "it was" else "they were"}.".takeIf { how.changed > 0 },
  ).joinToString(" ")

  private fun eraser(share: String) = Eraser(disk, share, root = "", advice = "Look at the folder again, and then try once more.")

  /** Finds out what deleting [entries], which are all in one folder, would delete. */
  suspend fun whatToDelete(entries: List<Entry>): Result<Doomed> = attempt(entries.first().share) {
    if (entries.any { it.isProtected }) throw NotPossible(PROTECTED)
    if (entries.any { it.isLink }) throw NotDeletable("This is a link to another place. Delete it on the PC instead.")
    val (folders, files) = entries.partition { it.isFolder }
    eraser(entries.first().share).picked(files.map { DoomedFile(it.path, it.sizeBytes, it.modifiedMillis) }, folders.map { it.path })
  }

  /** Deletes for good what the viewer has agreed to. */
  fun delete(doomed: Doomed, entries: List<Entry>) = start(Task.Delete, doomed.share) {
    total(doomed.files.size, 0)
    places += entries.map { it.share to it.path }
    var isFirst = true
    eraser(doomed.share).erase(doomed) {
      if (!isFirst) fileDone()
      isFirst = false
      file(it.name)
    }
    "${describe(entries)} deleted."
  }

  /** Copies [entries] into the Downloads folder of this device. */
  fun save(entries: List<Entry>) = start(Task.Save, entries.first().share) {
    val loads = Carrier(disk, onFile = ::file).run { entries.map(::load) }
    val bytes = loads.sumOf { it.bytes }
    total(loads.sumOf { it.files }, bytes)
    if (bytes > device.freeBytes) throw NotPossible("There is not enough room on this device: it needs ${formatSize(bytes)}, and ${formatSize(device.freeBytes)} are free.")
    fun save(load: Load, folder: String) {
      val entry = load.entry
      if (entry.isLink) return
      if (entry.isFolder) return load.content.forEach { save(it, listOf(folder, entry.name).filter { part -> part.isNotEmpty() }.joinToString("/")) }
      file(entry.name)
      disk.read(entry.share, entry.path).use { source ->
        device.save(folder, entry.name) { target -> pump(source, StreamTarget(target), ::bytes) }
      }
      fileDone()
    }
    loads.forEach { save(it, "") }
    "${describe(entries)} saved in Downloads, in the folder ${DeviceFiles.FOLDER}."
  }

  /** Copies files from this device into [folder]. */
  fun send(addresses: List<Uri>, folder: Entry) = start(Task.Send, folder.share) {
    val picked = addresses.map(device::about)
    total(picked.size, picked.sumOf { it.sizeBytes })
    places += folder.share to folder.path
    val carrier = Carrier(disk, onFile = ::file, onBytes = ::bytes)
    picked.forEach { file ->
      device.read(file.address).use { carrier.receive(file.name, it, folder.share, folder.path) }
      fileDone()
    }
    "${fileCount(picked.size)} added."
  }

  /** Gets a file onto this device for another app, see [toOpen]. */
  fun openElsewhere(entry: Entry) = start(Task.Open, entry.share) {
    total(1, entry.sizeBytes)
    file(entry.name)
    val place = device.placeToOpen(entry.name)
    if (entry.sizeBytes > device.cacheFreeBytes) throw NotPossible("There is not enough room on this device for ${formatSize(entry.sizeBytes)}.")
    disk.read(entry.share, entry.path).use { source ->
      place.outputStream().use { target -> pump(source, StreamTarget(target), ::bytes) }
    }
    toOpen.value = device.openWith(place)
    ""
  }

  /** What is known about the picture and the sound of a video. */
  suspend fun facts(entry: Entry): Result<Facts> = attempt(entry.share) { editor.look(videoOf(entry)).facts }

  private fun videoOf(entry: Entry) = videosIn(listOf(entry)).single()

  /** Makes something new out of the video [entry], and puts it beside it. The video itself stays as it is. */
  fun edit(entry: Entry, edit: Edit) = start(
    when (edit) {
      is Edit.Convert -> Task.Convert
      Edit.Sound -> Task.Sound
      is Edit.Split -> Task.Split
      is Edit.Clean -> Task.Clean
    }, entry.share,
  ) {
    file(entry.name)
    val source = editor.look(videoOf(entry))
    val base = entry.name.substringBeforeLast('.')
    var note: String? = null
    when (edit) {
      is Edit.Convert -> "“${make("$base.mp4", entry) { note = editor.convert(source, edit, it, ::share) }}” is ready."
      Edit.Sound -> "“${make("$base.m4a", entry) { editor.sound(source, it, ::share) }}” is ready."
      is Edit.Clean -> "“${make("$base (clean).mp4", entry) { editor.clean(source, edit, it, ::share) }}” is ready."
      is Edit.Split -> {
        total(edit.parts.size, 0)
        edit.parts.forEachIndexed { index, part -> make(if (edit.parts.size == 1) "$base (piece).mp4" else "$base (part ${index + 1}).mp4", entry) { editor.part(source, part, it, ::share) } }
        if (edit.parts.size == 1) "The piece is ready." else "${edit.parts.size} parts are ready."
      }
    } + (note?.let { " $it" } ?: "")
  }

  /** Puts [entries], which are all videos, one after the other into a new one beside the first. */
  fun join(entries: List<Entry>) = start(Task.Join, entries.first().share) {
    val sources = entries.map {
      file(it.name)
      editor.look(videoOf(it))
    }
    "“${make("${entries.first().name.substringBeforeLast('.')} (joined).mp4", entries.first()) { editor.join(sources, it, ::share) }}” is ready."
  }

  /** Returns the name that was free for it. */
  private fun Tally.make(name: String, beside: Entry, write: (PcOutput) -> Unit): String {
    if (childOf(beside.folder, name).let { Entry(beside.share, it, isFolder = false).isProtected }) throw NotPossible(PROTECTED)
    places += beside.share to beside.folder
    val made = Carrier(disk, onFile = ::file).make(name, beside.share, beside.folder) { target ->
      val output = PcOutput(target)
      write(output)
      output.close()
      output.size
    }
    fileDone()
    return made
  }

  private companion object {
    const val PROTECTED = "Windows needs this folder. Without it the PC may not start any more, so the app leaves it alone."
    const val MOST_LISTINGS = 200
    const val MOST_FOUND = 300
    const val MOST_TEXT = 512 * 1024
  }
}

fun fileCount(count: Int) = if (count == 1) "1 file" else "$count files"
/** "Film.mkv", "3 folders" or "5 items". */
fun describe(entries: List<Entry>) = when {
  entries.size == 1 -> "“${entries.single().name}”"
  entries.all { !it.isFolder } -> fileCount(entries.size)
  entries.all { it.isFolder } -> "${entries.size} folders"
  else -> "${entries.size} items"
}
