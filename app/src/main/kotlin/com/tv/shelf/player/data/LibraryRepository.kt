package com.tv.shelf.player.data

import android.os.SystemClock
import com.hierynomus.mserref.NtStatus
import com.hierynomus.smbj.share.File
import com.rapid7.client.dcerpc.RPCException
import com.tv.shelf.player.smb.Doomed
import com.tv.shelf.player.smb.Eraser
import com.tv.shelf.player.smb.FilesOfPc
import com.tv.shelf.player.smb.NotDeletable
import com.tv.shelf.player.smb.PartlyDeleted
import com.tv.shelf.player.smb.RemoteFiles
import com.tv.shelf.player.smb.SmbPool
import com.tv.shelf.player.smb.VideoScanner
import com.tv.shelf.player.smb.apiStatus
import com.tv.shelf.player.smb.asIOException
import com.tv.shelf.player.smb.causes
import com.tv.shelf.player.smb.rethrowIfInterrupted
import com.tv.shelf.player.torrent.FoundTorrent
import com.tv.shelf.player.torrent.FoundTorrents
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Why something was not deleted. After a partial one some of it is gone. */
class DeleteProblem(val text: String, val isPartial: Boolean)

data class LibraryState(
  val pcs: List<PcConfig>,
  val drives: List<Drive> = emptyList(),
  val isScanning: Boolean = false,
  /** What went wrong with a PC in the last scan, by its id. Its drives from an earlier scan stay available. */
  val problems: Map<String, String> = emptyMap(),
  /** The PCs that did not answer last time, by id. Unlike [problems], it stays while a new scan runs. */
  val unreachable: Set<String> = emptySet(),
  /** Drives that could not be opened, with the reason, by the id of their PC. */
  val skipped: Map<String, List<String>> = emptyMap(),
) {
  val error: String? get() = problems.values.joinToString(" ").ifEmpty { null }
  val videos: List<Video> by lazy { drives.flatMap { it.root.allVideos() } }

  fun folder(id: String): Folder? = drives.firstNotNullOfOrNull { it.root.find(id) }

  /** The rest of a series folder plays on by itself; loose files do not. */
  fun queueFor(video: Video): List<Video> {
    val parent = drives.firstNotNullOfOrNull { it.root.parentOf(video) }
    val isDriveRoot = drives.any { it.root.id == parent?.id }
    if (parent == null || isDriveRoot) return listOf(video)
    // Videos lifted out of their own folders (see VideoScanner) are separate films, not episodes.
    return parent.videos.filter { it.directory == video.directory }
  }
}

class LibraryRepository(private val store: ConfigStore, private val saved: SavedLibrary, private val scope: CoroutineScope) {
  // Starts with what the last scan found; the first refresh brings it up to date.
  private val mutableState = MutableStateFlow(store.load().let { LibraryState(it, saved.load(ownerOf(it))) })
  val state: StateFlow<LibraryState> = mutableState

  private val pools = ConcurrentHashMap(mutableState.value.pcs.associate { it.id to SmbPool(it) })
  /** One change of the list of PCs at a time. */
  private val changes = Mutex()
  private var scan: Job? = null
  private var lastScanAt = 0L
  /** How long that scan took. Whole drives are not looked through all the time. */
  private var tookMs = 0L
  /** While somebody watches a film, it gets all of the network, and looking for others waits. */
  val isWatching = MutableStateFlow(false)
  /** Somebody is moving around in the app, which should not stutter for the sake of videos that may be new. */
  fun viewerIsBusy() { busyUntil = SystemClock.elapsedRealtime() + 700 }
  @Volatile private var busyUntil = 0L

  /** Opens a file on whichever PC [share] is. Blocks. */
  fun open(share: String, path: String): File = pool(PcShare.pcId(share)).open(PcShare.name(share), path)

  fun pool(pcId: String): SmbPool = pools[pcId] ?: throw IOException("This PC was removed")
  fun labelOf(share: String) = mutableState.value.pcs.firstOrNull { it.id == PcShare.pcId(share) }?.label ?: "The PC"

  /** Every PC with a way to look through all of it. Unless [isFresh], with the drives it had last time. */
  fun sources(isFresh: Boolean): List<Pair<PcConfig, RemoteFiles>> = mutableState.value.pcs.mapNotNull { pc ->
    val pool = pools[pc.id] ?: return@mapNotNull null
    val files = FilesOfPc(pc.id, pool)
    pc to object : RemoteFiles by files {
      override fun shareNames() = (if (isFresh) pool.shareNames() else pool.knownShareNames()).map { PcShare.of(pc.id, it) }
    }
  }
  fun pcOf(share: String) = PcShare.pcId(share)
  /** Whether the PC did answer, only not as hoped. */
  fun isRefusal(e: IOException) = e.apiStatus() != null

  /** The torrent files right in the Downloads folders of the PCs, the newest first. Wherever the app looks for videos. */
  suspend fun torrentFiles(): FoundTorrents = coroutineScope {
    val state = mutableState.value
    val places = state.drives.groupBy({ it.share }, { it.root.path }).flatMap { (share, paths) ->
      // Some may have no videos yet, and are not among the places with any.
      val accounts = paths.filter { it.startsWith("Users\\", ignoreCase = true) }.map { it.split('\\').take(2).joinToString("\\") + "\\Downloads" }
      if (VideoScanner.isDownloads(PcShare.name(share))) listOf(share to "")
      else (paths.filter { VideoScanner.isDownloads(it.substringAfterLast('\\')) } + "Downloads" + accounts).distinctBy { it.lowercase() }.map { share to it }
    }
    val answers = places.map { (share, path) ->
      async {
        val pool = pools[PcShare.pcId(share)] ?: return@async null
        // Not as a part of this: the drives of a PC that is off wait for each other, and nobody can interrupt that.
        val answer = scope.async(Dispatchers.IO) { runCatching { pool.list(PcShare.name(share), path) }.getOrElse { if (it.apiStatus() in GONE) emptyList() else null } }
        val entries = withTimeoutOrNull(ANSWER_MS) { answer.await() } ?: return@async null
        entries.filter { !it.isDirectory && it.name.endsWith(".torrent", ignoreCase = true) }
          .map { FoundTorrent(it.name.dropLast(8), share, if (path.isEmpty()) it.name else "$path\\${it.name}", it.modifiedMillis) }
      }
    }.awaitAll()
    val silent = places.filterIndexed { index, _ -> answers[index] == null }.map { (share, _) -> PcShare.pcId(share) }.toSet()
    FoundTorrents(answers.filterNotNull().flatten().sortedByDescending { it.modifiedMillis }, state.pcs.filter { it.id in silent }.map { it.label })
  }

  /** All of a small file. */
  suspend fun read(share: String, path: String, most: Int): ByteArray = runInterruptible(Dispatchers.IO) {
    try {
      open(share, path).use { file ->
        val size = file.fileInformation.standardInformation.endOfFile
        if (size > most) throw IOException("$path is too large")
        val bytes = ByteArray(size.toInt())
        var at = 0
        while (at < bytes.size) {
          val count = file.read(bytes, at.toLong(), at, bytes.size - at)
          if (count <= 0) throw IOException("$path ended early")
          at += count
        }
        bytes
      }
    } catch (e: Exception) {
      // The library has exceptions of its own for a lost connection.
      e.rethrowIfInterrupted()
      throw e.asIOException()
    }
  }

  /** Scans when nothing has been loaded yet or the list is old, and otherwise only what failed. Cheap to call often. */
  fun refreshIfStale() {
    if (scan?.isActive == true) return
    val isOld = lastScanAt == 0L || SystemClock.elapsedRealtime() - lastScanAt > maxOf(STALE_MS, (tookMs * 20).coerceAtMost(LONG_STALE_MS))
    if (isOld) refresh() else mutableState.value.let { state -> scan(state.pcs.filter { it.id in state.problems }) }
  }

  /** Scans all PCs side by side. Each one's videos appear as soon as it is done, whatever the others do. */
  fun refresh() = scan(mutableState.value.pcs)

  private fun scan(pcs: List<PcConfig>) {
    if (pcs.isEmpty()) return
    scan?.cancel()
    // Marked right away, so nobody takes the moment before the scan starts for the end of one.
    mutableState.update { it.copy(isScanning = true, problems = it.problems - pcs.map { pc -> pc.id }.toSet()) }
    scan = scope.launch {
      val startedAt = SystemClock.elapsedRealtime()
      val answered = coroutineScope { pcs.map { async { refresh(it) } }.awaitAll() }
      mutableState.update { it.copy(isScanning = false) }
      if (answered.any { it }) {
        if (pcs.size == mutableState.value.pcs.size) {
          lastScanAt = SystemClock.elapsedRealtime()
          tookMs = lastScanAt - startedAt
        }
        save()
      }
    }
  }

  private val changedShares = mutableSetOf<String>()
  private var secondLook: Job? = null

  /** Something has changed at these places, each a share and a path. If it looks for videos there, it looks at those drives again, after what is going on now. */
  fun lookAgain(places: List<Pair<String, String>>) {
    val shares = places.filter { (share, path) ->
      val place = if (path.isEmpty()) PcShare.name(share) else "${PcShare.name(share)}\\$path"
      val chosen = mutableState.value.pcs.firstOrNull { it.id == PcShare.pcId(share) }?.places ?: return@filter false
      chosen.isEmpty() || chosen.any { PcPlace.isWithin(it, place) || PcPlace.isWithin(place, it) }
    }.map { it.first }
    synchronized(changedShares) {
      changedShares += shares
      if (changedShares.isNotEmpty() && secondLook == null) secondLook = scope.launch { lookAtChanged() }
    }
  }

  private suspend fun lookAtChanged() {
    while (true) {
      // Often there is more to come.
      delay(1_500)
      scan?.join()
      val share = synchronized(changedShares) { changedShares.firstOrNull().also { if (it == null) secondLook = null else changedShares -= it } } ?: return
      val pc = mutableState.value.pcs.firstOrNull { it.id == PcShare.pcId(share) } ?: continue
      val pool = pools[pc.id] ?: continue
      try {
        val paths = pc.places.filter { PcPlace.share(it).equals(PcShare.name(share), ignoreCase = true) }.map(PcPlace::path).ifEmpty { listOf("") }
        val scanner = scannerFor(pc, pool)
        val found = paths.flatMap { scanner.scan(share, it) }
        mutableState.update { state ->
          if (pc !in state.pcs) return@update state
          val at = state.drives.indexOfFirst { it.share == share }.let { if (it < 0) state.drives.size else it }
          val others = state.drives.filter { it.share != share }
          state.copy(drives = VideoScanner.withoutRepeats(others.take(at) + found + others.drop(at)))
        }
        save()
      } catch (_: IOException) {
        // The next scan will say what is wrong.
      }
    }
  }

  private fun scannerFor(pc: PcConfig, pool: SmbPool) = VideoScanner(FilesOfPc(pc.id, pool), rest = {
    isWatching.first { !it }
    if (SystemClock.elapsedRealtime() < busyUntil) delay(400)
  })

  private suspend fun refresh(pc: PcConfig): Boolean {
    fun failed(problem: String) =
      mutableState.update { it.copy(problems = it.problems + (pc.id to problem), unreachable = it.unreachable + pc.id) }
    if (pc.needsPassword) {
      failed("Open Settings and enter the password for ${pc.username} on ${pc.label}.")
      return false
    }
    return try {
      val (drives, skipped) = scan(pc, pools.getValue(pc.id)) { drive -> mutableState.update { it.with(drive) } }
      mutableState.update { it.with(pc, drives, skipped) }
      true
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      currentCoroutineContext().ensureActive()
      failed(explain(e, pc))
      false
    }
  }

  /** In the place of what was there last time. What is gone from a PC goes when the scan is finished. */
  private fun LibraryState.with(found: Drive): LibraryState {
    val at = drives.indexOfFirst { it.share == found.share && it.root.path == found.root.path }
    if (pcs.none { it.id == PcShare.pcId(found.share) } || at >= 0 && drives[at] == found) return this
    val now = if (at < 0) drives + found else drives.toMutableList().also { it[at] = found }
    // Other folders may have been chosen since, one inside the other. No video may be there twice.
    val ids = found.root.allVideos().map { it.id }.toSet()
    return copy(drives = VideoScanner.withoutRepeats(now.filter { it === found || it.share != found.share || it.root.allVideos().none { video -> video.id in ids } }))
  }

  private fun LibraryState.with(pc: PcConfig, found: List<Drive>, skippedShares: List<String>) = copy(
    // In the order of the PCs, so nothing jumps around when another one is faster this time.
    drives = pcs.flatMap { p -> if (p.id == pc.id) found else drives.filter { PcShare.pcId(it.share) == p.id } },
    skipped = if (skippedShares.isEmpty()) skipped - pc.id else skipped + (pc.id to skippedShares),
    problems = problems - pc.id,
    unreachable = unreachable - pc.id,
  )

  /** Call when [video] could not be read, so other copies are used until a scan of its PC works again. */
  fun markUnreachable(video: Video) = mutableState.update { it.copy(unreachable = it.unreachable + PcShare.pcId(video.share)) }

  /**
   * Tries [config] and keeps it only if it works: instead of the PC with the same id, or as another one if [isNew].
   * Returns what went wrong, or null. Its videos are looked for afterwards, which can take a while.
   */
  suspend fun connect(config: PcConfig, isNew: Boolean): String? {
    val others = mutableState.value.pcs.filter { isNew || it.id != config.id }
    if (others.any { it.host.equals(config.host, ignoreCase = true) && it.username.equals(config.username, ignoreCase = true) }) {
      return "${config.host} is in your list already. Choose it there to change it."
    }
    // The folders have a page of their own, where they may have been changed since.
    val pc = if (!isNew) config.copy(folders = mutableState.value.pcs.firstOrNull { it.id == config.id }?.folders.orEmpty())
    else config.copy(id = if (others.isEmpty()) "" else withContext(Dispatchers.IO) { store.newId() })
    val pool = SmbPool(pc)
    try {
      tryOut(pc, pool)
      // Leaving the screen may stop the attempt, but not the change halfway.
      scope.async { keep(pc, isNew, pool) }.await()
      return null
    } catch (e: Exception) {
      if (e is CancellationException) {
        // The change may be under way already, and then it needs the pool.
        scope.launch(Dispatchers.IO) { changes.withLock { if (pools[pc.id] !== pool) pool.close() } }
        throw e
      }
      scope.launch(Dispatchers.IO) { if (pools[pc.id] !== pool) pool.close() }
      return explain(e, pc)
    }
  }

  /** Fails unless at least one of its drives can be opened. */
  private suspend fun tryOut(pc: PcConfig, pool: SmbPool) = runInterruptible(Dispatchers.IO) {
    val shares = pool.shareNames()
    if (shares.isEmpty()) throw sharesNothing(pc)
    var problem: IOException? = null
    val isOpen = shares.any { share ->
      try {
        pool.list(share, "")
        true
      } catch (e: IOException) {
        // The PC refused this one drive. Anything else means the PC itself is gone.
        if (e.apiStatus() == null) throw e
        problem = problem ?: e
        false
      }
    }
    if (!isOpen) throw problem!!
  }

  private suspend fun keep(pc: PcConfig, isNew: Boolean, pool: SmbPool) = changes.withLock {
    scan?.cancelAndJoin()
    val before = mutableState.value.pcs
    val pcs = if (isNew || before.none { it.id == pc.id }) before + pc else before.map { if (it.id == pc.id) pc else it }
    // First, so that nothing has changed yet if the TV cannot save it.
    withContext(Dispatchers.IO) { store.save(pcs, changed = pc) }
    val old = pools.put(pc.id, pool)
    val isSame = before.any { it.id == pc.id && it.owner == pc.owner }
    mutableState.update { state ->
      state.copy(
        pcs = pcs,
        // What was found with another address or account says nothing about this one.
        drives = state.drives.filter { isSame || PcShare.pcId(it.share) != pc.id },
        skipped = state.skipped - pc.id,
        problems = state.problems - pc.id,
        unreachable = state.unreachable - pc.id,
      )
    }
    save()
    if (old != null) withContext(Dispatchers.IO) { old.close() }
    refresh()
  }

  /** From now on looks for videos only in these [places] of a PC, or everywhere if there are none. */
  fun lookIn(pcId: String, places: List<String>) {
    scope.launch {
      changes.withLock {
        val before = mutableState.value.pcs
        val pc = before.firstOrNull { it.id == pcId }?.copy(folders = places.joinToString("|")) ?: return@withLock
        if (pc in before) return@withLock
        scan?.cancelAndJoin()
        val pcs = before.map { if (it.id == pcId) pc else it }
        withContext(Dispatchers.IO) { store.save(pcs, changed = pc, keepsPassword = true) }
        // What it has found so far stays until it has looked again.
        mutableState.update { it.copy(pcs = pcs) }
        save()
        refresh()
      }
    }
  }

  /** The folders in a [place] of a PC, or its drives, to choose from. */
  suspend fun foldersIn(pc: PcConfig, place: String?): Result<List<String>> = if (pc.needsPassword) Result.failure(IOException("Enter the password for ${pc.username} first.")) else try {
    Result.success(runInterruptible(Dispatchers.IO) {
      val pool = pool(pc.id)
      if (place == null) pool.shareNames()
      else pool.list(PcPlace.share(place), PcPlace.path(place)).filter { it.isDirectory && !it.isHidden }.map { "$place\\${it.name}" }.sortedWith(NaturalOrder)
    })
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    currentCoroutineContext().ensureActive()
    Result.failure(IOException(explain(e, pc)))
  }

  /**
   * Takes over what another device of the viewer has changed, without trying whether it works: [new] PCs, [changed] ones and
   * the ids of [removed] ones. Where one comes without a password, a changed one keeps its own if it is still the same account,
   * and the others are asked for it in Settings. Returns the ids of the new ones.
   */
  suspend fun adopt(new: List<PcConfig>, changed: List<PcConfig>, removed: Set<String>): List<String> = scope.async {
    changes.withLock {
      scan?.cancelAndJoin()
      val before = mutableState.value.pcs.filter { it.id !in removed }
      val stay = before.map { pc -> changed.firstOrNull { it.id == pc.id }?.let(pc::changedTo) ?: pc }
      val different = stay - before.toSet()
      // Never the id of the first one, which may have belonged to a PC that is removed just now.
      val added = new.map { pc -> pc.copy(id = withContext(Dispatchers.IO) { store.newId() }) }
      val pcs = stay + added
      withContext(Dispatchers.IO) {
        store.save(pcs)
        different.forEach { pc -> store.save(pcs, changed = pc, keepsPassword = before.any { it.id == pc.id && it.isSameAccount(pc) && it.password == pc.password }) }
      }
      val old = removed.mapNotNull { pools.remove(it) } + (different + added).mapNotNull { pools.put(it.id, SmbPool(it)) }
      mutableState.update { state ->
        // The drives of a changed PC stay until it has answered.
        state.copy(
          pcs = pcs,
          drives = state.drives.filter { PcShare.pcId(it.share) !in removed },
          skipped = state.skipped - removed,
          problems = state.problems - removed,
          unreachable = state.unreachable - removed,
          isScanning = false,
        )
      }
      withContext(Dispatchers.IO) { old.forEach { it.close() } }
      save()
      refresh()
      added.map { it.id }
    }
  }.await()

  /** Forgets a PC with its login. Its files are not touched. Goes on when the caller is cancelled. */
  suspend fun remove(pcId: String) = scope.async {
    changes.withLock {
      val wasScanning = scan?.isActive == true
      scan?.cancelAndJoin()
      val pcs = mutableState.value.pcs.filter { it.id != pcId }
      withContext(Dispatchers.IO) { store.save(pcs) }
      mutableState.update { state ->
        state.copy(
          pcs = pcs,
          drives = state.drives.filter { PcShare.pcId(it.share) != pcId },
          skipped = state.skipped - pcId,
          problems = state.problems - pcId,
          unreachable = state.unreachable - pcId,
          isScanning = false,
        )
      }
      withContext(Dispatchers.IO) { pools.remove(pcId)?.close() }
      save()
      if (wasScanning) refresh()
    }
  }.await()

  /** For exactly these [paths], and nothing outside the folder they were found in. */
  private fun eraser(share: String, paths: List<String>): Eraser {
    val root = mutableState.value.drives.filter { it.share == share }.map { it.root.path }.filter { root -> paths.all { Eraser.isInside(root, it) } }.maxByOrNull { it.length }
      ?: throw NotDeletable("It is not in your library any more.")
    val pool = pools[PcShare.pcId(share)] ?: throw NotDeletable("This PC was removed.")
    return Eraser(pool, PcShare.name(share), root)
  }

  /** Finds out what deleting a video, or a folder with everything in it, would delete. */
  suspend fun whatToDelete(video: Video?, folder: Folder?): Result<Doomed> = withContext(Dispatchers.IO) {
    val share = video?.share ?: folder!!.share
    try {
      if (folder != null && VideoScanner.isBroad(share, folder.path)) throw NotDeletable("This folder may hold much more than videos. Delete it in Files, where you can see what is in it.")
      val found = runInterruptible { eraser(share, listOf(folder?.path ?: video!!.path)).let { if (folder != null) it.folder(folder.path) else it.video(video!!) } }
      Result.success(found.copy(share = share))
    } catch (e: IOException) {
      Result.failure(NotDeletable(whyNotDeleted(e, share)))
    }
  }

  /** Deletes it for good. Returns what went wrong, or null. Goes on when the caller is cancelled. */
  suspend fun delete(doomed: Doomed): DeleteProblem? = scope.async {
    changes.withLock {
      var wasScanning = stopScan()
      val problem = try {
        withContext(Dispatchers.IO) { eraser(doomed.share, doomed.files.map { it.path } + doomed.folders).erase(doomed) }
        null
      } catch (e: PartlyDeleted) {
        DeleteProblem("${if (e.count == 1) "1 file is" else "${e.count} files are"} gone, ${if (e.all) "only the folder is still there" else "the rest is still there"}. ${whyNotDeleted(e.cause as IOException, doomed.share)}", isPartial = true)
      } catch (e: IOException) {
        DeleteProblem(whyNotDeleted(e, doomed.share), isPartial = false)
      }
      // One that began in the meantime may have seen what is gone now.
      if (stopScan()) wasScanning = true
      if (problem == null) {
        mutableState.update { state -> state.copy(drives = state.drives.map { if (it.share == doomed.share) it.copy(root = it.root.without(doomed)) else it }) }
        save()
      }
      if (wasScanning || problem != null) refresh()
      problem
    }
  }.await()

  /** Returns whether there was one going on. */
  private suspend fun stopScan(): Boolean {
    val wasScanning = scan?.isActive == true
    scan?.cancelAndJoin()
    mutableState.update { it.copy(isScanning = false) }
    return wasScanning
  }

  private fun whyNotDeleted(e: IOException, share: String): String {
    val pc = mutableState.value.pcs.firstOrNull { it.id == PcShare.pcId(share) }?.label ?: "The PC"
    return when (val status = e.apiStatus()) {
      null -> if (e is NotDeletable) e.message!! else "$pc is not answering."
      NtStatus.STATUS_ACCESS_DENIED -> "$pc does not let this account delete here. On the PC, open Advanced Sharing for the drive, then Permissions, and tick “Change”."
      NtStatus.STATUS_SHARING_VIOLATION, NtStatus.STATUS_DELETE_PENDING -> "Something is using it, on $pc or on another device. Close it there and try again."
      NtStatus.STATUS_CANNOT_DELETE -> "It is write-protected on $pc."
      NtStatus.STATUS_DIRECTORY_NOT_EMPTY -> "The folder is not empty yet. Something in it is still in use, or was added in the meantime."
      NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND -> "It is not there any more."
      else -> "$pc answered with an error (${status.name})."
    }
  }

  private suspend fun save() = withContext(Dispatchers.IO) { mutableState.value.let { saved.save(ownerOf(it.pcs), it.drives) } }

  private fun ownerOf(pcs: List<PcConfig>) = pcs.joinToString("\n") { if (it.folders.isEmpty()) it.owner else "${it.owner}|${it.folders}" }

  private fun sharesNothing(pc: PcConfig) = LibraryException("${pc.label} answered, but it is not sharing any drives with this account.")

  private suspend fun scan(pc: PcConfig, pool: SmbPool, onFound: (Drive) -> Unit): Pair<List<Drive>, List<String>> = coroutineScope {
    // Once, before several ask at the same time.
    runInterruptible(Dispatchers.IO) { pool.signIn() }
    val places = pc.places.ifEmpty { runInterruptible(Dispatchers.IO) { pool.shareNames() } }
    if (places.isEmpty()) throw sharesNothing(pc)
    val scanner = scannerFor(pc, pool)
    val results = places.map { place ->
      async {
        place to try {
          Result.success(scanner.scan(PcShare.of(pc.id, PcPlace.share(place)), PcPlace.path(place), onFound))
        } catch (e: IOException) {
          // The PC refused this one drive. Anything else means the PC itself is gone.
          if (e.apiStatus() == null) throw e
          Result.failure(e)
        }
      }
    }.awaitAll()

    val drives = VideoScanner.withoutRepeats(results.flatMap { it.second.getOrNull().orEmpty() })
    val skipped = results.filter { it.second.isFailure }.map { (place, result) ->
      val why = when (result.exceptionOrNull()?.apiStatus()) {
        NtStatus.STATUS_ACCESS_DENIED -> "no permission"
        in GONE -> "not there any more"
        else -> "could not open"
      }
      "${PcPlace.label(place)} ($why)"
    }
    if (drives.isEmpty()) throw LibraryException("The app could not look for videos on ${pc.label}: ${skipped.joinToString()}.")
    drives to skipped
  }

  /** Why nothing can be seen of a PC. */
  fun explain(e: Exception, config: PcConfig): String {
    val status = e.apiStatus()
    return when {
      e is LibraryException -> e.message!!
      status in BAD_LOGIN -> "${config.label} did not accept that username and password."
      status == NtStatus.STATUS_ACCESS_DENIED || e.causes().any { it is RPCException } ->
        "${config.label} refused to list its drives. Check the account, or type the share names in Settings."
      e.causes().any { it is UnknownHostException } ->
        "No PC called “${config.host}” was found. Try its IP address instead, such as 192.168.1.20."
      status != null -> "${config.label} answered with an error (${status.name})."
      else -> "Can't reach ${config.label}. Check that the PC is awake, on the same network, and has file sharing turned on."
    }
  }

  private class LibraryException(message: String) : IOException(message)

  private companion object {
    const val STALE_MS = 5 * 60_000L
    const val LONG_STALE_MS = 60 * 60_000L
    /** How long the viewer waits for a PC with nothing else to look at. */
    const val ANSWER_MS = 10_000L
    val GONE = setOf(NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NO_SUCH_FILE)
    val BAD_LOGIN = setOf(
      NtStatus.STATUS_LOGON_FAILURE,
      NtStatus.STATUS_PASSWORD_EXPIRED,
      NtStatus.STATUS_ACCOUNT_DISABLED,
      NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED,
    )
  }
}
