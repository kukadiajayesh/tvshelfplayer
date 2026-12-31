package com.tv.shelf.player.torrent

import android.content.Context
import android.util.Log
import com.tv.shelf.player.data.NaturalOrder
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.ui.formatSize
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.ErrorCode
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.load_torrent_limits
import org.libtorrent4j.swig.settings_pack.bool_types
import org.libtorrent4j.swig.settings_pack.int_types

sealed interface TorrentState {
  data object None : TorrentState
  /** Asking others what is in it. That can take a while with a link, and does not with a file. */
  data class Looking(val name: String, val peers: Int) : TorrentState
  data class Ready(val name: String, val videos: List<Video>) : TorrentState
  data class Problem(val name: String, val message: String) : TorrentState
}

/** With a message for the viewer. */
class TorrentException(message: String) : IOException(message)

class TorrentSpeed(val bytesPerSecond: Int, val peers: Int)

/**
 * Watches videos while they are being downloaded with BitTorrent, one torrent at a time. What has been downloaded is
 * only kept until [close]: a TV has little room, and nobody would think of clearing it up.
 */
class Torrents(private val context: Context, private val scope: CoroutineScope, private val later: WatchLater) {
  private val mutableState = MutableStateFlow<TorrentState>(TorrentState.None)
  val state: StateFlow<TorrentState> = mutableState
  /** What another app has asked to open. The viewer still has to agree. */
  val offered = MutableStateFlow<TorrentSource?>(null)
  /** What is open, or was tried last. */
  var source: TorrentSource? = null
    private set

  private class Opened(val hash: String, val handle: TorrentHandle, val files: List<TorrentFile>, val offsets: LongArray, val folder: File, val pieceLength: Int, val videos: List<Video>) {
    /** The files that are being downloaded. */
    val wanted = mutableSetOf<Int>()
  }

  /** One torrent is opened or closed at a time. */
  private val changes = Mutex()
  private var job: Job? = null
  /** For all that is native: a session must not end while somebody asks it something. */
  private val native = Any()
  private var session: SessionManager? = null
  private var opened: Opened? = null
  @Volatile private var isPaused = false

  init {
    // Left behind if the app was killed.
    scope.launch(Dispatchers.IO) { changes.withLock { if (session == null) folders().forEach { it.deleteRecursively() } } }
  }

  /** Counts up with every [open] and [close]. What an earlier one still has to say does not matter any more. */
  private var turn = 0

  @Synchronized
  private fun begin(state: TorrentState): Int {
    job?.cancel()
    mutableState.value = state
    return ++turn
  }

  @Synchronized
  private fun tell(turn: Int, state: TorrentState) { if (turn == this.turn) mutableState.value = state }

  fun open(source: TorrentSource) {
    if (offered.value === source) offered.value = null
    this.source = source
    val turn = begin(TorrentState.Looking(source.name, 0))
    fun failed(message: String) {
      end()
      tell(turn, TorrentState.Problem(source.name, message))
    }
    job = scope.launch(Dispatchers.IO) {
      changes.withLock {
        end()
        try {
          val found = find(source, turn)
          val video = found.videos.firstOrNull() ?: throw TorrentException("There is no video in this torrent.")
          synchronized(native) {
            opened = found
            prepare(found, video)
          }
          val name = nameOf(found) ?: source.name
          later.learned(source.id, name, found.hash)
          tell(turn, TorrentState.Ready(name, found.videos))
        } catch (e: CancellationException) {
          end()
          throw e
        } catch (e: TorrentException) {
          failed(e.message!!)
        } catch (e: IOException) {
          Log.w(TAG, "Could not open it", e)
          failed(if (source.file == null) "The website did not answer. Check the link and the internet connection." else "It could not be opened.")
        } catch (e: LinkageError) {
          // Only the processors of nearly all TVs and phones are supported.
          Log.w(TAG, "No engine", e)
          failed("Torrents don't work on this device.")
        }
      }
    }
  }

  /** Stops downloading and sharing, and deletes what there is of it. */
  fun close() {
    begin(TorrentState.None)
    job = scope.launch(Dispatchers.IO) { changes.withLock { end() } }
  }

  /** How many pages about it there are. A link from a browser may open a second one on top of the player. */
  private var pages = 0
  fun enter() { pages++ }
  /** The last one closes it, unless it comes back at once, as after a change of the font size. */
  fun leave(isComingBack: Boolean) { if (--pages == 0 && !isComingBack) close() }

  /** While nobody looks at the app nothing is downloaded or shared. */
  fun pause(isPaused: Boolean) {
    this.isPaused = isPaused
    // Several may overtake each other, so each applies what counts by then.
    scope.launch(Dispatchers.IO) { synchronized(native) { session?.let { if (this@Torrents.isPaused) it.pause() else it.resume() } } }
  }

  /** The videos to play one after the other, if [id] is one of them. */
  fun queueWith(id: String): List<Video> = (state.value as? TorrentState.Ready)?.videos?.takeIf { all -> all.any { it.id == id } }.orEmpty()

  suspend fun speed(): TorrentSpeed = withContext(Dispatchers.IO) {
    synchronized(native) { opened?.handle?.takeIf { it.isValid }?.status()?.let { TorrentSpeed(it.downloadPayloadRate(), it.numPeers()) } ?: TorrentSpeed(0, 0) }
  }

  /** Null if there is room for the rest of [video], or else why not. */
  fun whyNoRoom(video: Video): String? {
    val (free, missing) = synchronized(native) {
      val torrent = opened?.takeIf { it.handle.isValid } ?: return null
      val index = fileIndexOf(video.path)
      torrent.folder.usableSpace - SPARE_ROOM to video.sizeBytes - (torrent.handle.fileProgress().getOrNull(index) ?: 0L)
    }
    return if (missing <= free) null else "This video needs ${formatSize(missing)} more, and this device has only ${formatSize(free.coerceAtLeast(0))} left for it."
  }

  private fun folders() = listOfNotNull(context.cacheDir, context.externalCacheDir).map { it.resolve("torrents") }

  private suspend fun find(source: TorrentSource, turn: Int): Opened {
    val folder = folders().maxBy { it.parentFile?.usableSpace ?: 0L }
    if (!folder.mkdirs() && !folder.isDirectory) throw TorrentException("This device has no room for it.")
    val params = runInterruptible { paramsOf(source, folder) }
    params.savePath = folder.path
    // Nothing until the viewer has chosen a video.
    params.setFlags(TorrentFlags.DEFAULT_DONT_DOWNLOAD)
    val handle = synchronized(native) {
      val session = SessionManager().also { session = it }
      val settings = SettingsPack().connectionsLimit(100).uploadRateLimit(MAX_UPLOAD).forWatching()
      // Without this the engine maps whole files into memory, for which many TVs have no room.
      session.start(SessionParams(settings).apply { setPosixDiskIO() })
      if (isPaused) session.pause()
      val error = ErrorCode(error_code())
      SessionHandle(session.swig()).addTorrent(params, error).also { if (error.isError || !it.isValid) throw TorrentException("This torrent could not be opened.") }
    }
    var waited = 0L
    while (true) {
      val info = synchronized(native) { handle.torrentFile()?.takeIf { it.isValid } }
      if (info != null) {
        val storage = info.files()
        val real = (0 until storage.numFiles()).filter { !storage.padFileAt(it) }
        val files = real.map { TorrentFile(it, storage.filePath(it), storage.fileSize(it)) }
        val hash = handle.infoHash().toHex()
        val videos = videosOf(hash, files).sortedWith(compareBy(NaturalOrder) { it.title.name })
        return Opened(hash, handle, files, LongArray(storage.numFiles(), storage::fileOffset), folder, info.pieceLength(), videos)
      }
      if (waited > LOOK_FOR_MS) throw TorrentException("Nobody who has it answered. Try again later, or another torrent.")
      tell(turn, TorrentState.Looking(source.name, synchronized(native) { handle.status().numPeers() }))
      delay(500)
      // In the background nobody is asked.
      if (!isPaused) waited += 500
      // Without trackers only the directory that all share, the DHT, knows who has it. It takes a while to get into it,
      // and the engine asks right at the start and then not for a quarter of an hour.
      if (waited % 4_000 == 0L) synchronized(native) { if (handle.status().numPeers() == 0) handle.forceDHTAnnounce() }
    }
  }

  /** The engine is made for whole downloads, where one late block does not matter. Here everything would wait for it. */
  private fun SettingsPack.forWatching() = apply {
    // Nobody gets more to send than they manage in a second, and somebody else is asked soon if they don't.
    setInteger(int_types.request_queue_time.swigValue(), 1)
    setInteger(int_types.piece_timeout.swigValue(), 3)
    setInteger(int_types.request_timeout.swigValue(), 6)
    // Usually it begins with pieces from anywhere.
    setInteger(int_types.initial_picker_threshold.swigValue(), 0)
    // To have many to choose from right at the beginning.
    setInteger(int_types.connection_speed.swigValue(), 100)
    setInteger(int_types.torrent_connect_boost.swigValue(), 80)
    // While the viewer has not chosen yet nothing is wanted from anybody, but they are needed in a moment.
    setBoolean(bool_types.close_redundant_connections.swigValue(), false)
  }

  private fun paramsOf(source: TorrentSource, folder: File): AddTorrentParams {
    val link = source.link
    if (link != null && !link.startsWith("https:", ignoreCase = true)) return try {
      AddTorrentParams.parseMagnetUri(link)
    } catch (e: IllegalArgumentException) {
      throw TorrentException("This link does not work.")
    }
    // Read from disk, because only that way the engine also returns who has it.
    val file = folder.resolve("opened.torrent").apply { writeBytes(source.file ?: download(link!!)) }
    val error = error_code()
    val params = libtorrent.load_torrent_file(file.path, error, load_torrent_limits())
    file.delete()
    if (error.failed()) throw TorrentException("This is not a torrent file, or it is damaged.")
    return AddTorrentParams(params)
  }

  private fun download(link: String): ByteArray {
    val connection = URL(link).openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = 20_000
      connection.readTimeout = 20_000
      if (connection.responseCode != 200) throw TorrentException("The website did not give the torrent (${connection.responseCode}).")
      val bytes = connection.inputStream.use { it.readUpTo(TorrentSource.MAX_FILE + 1) }
      if (bytes.size > TorrentSource.MAX_FILE) throw TorrentException("This is not a torrent file.")
      return bytes
    } finally {
      connection.disconnect()
    }
  }

  /** Players read the beginning and the end first. With both there already, playing starts sooner. */
  private fun prepare(torrent: Opened, video: Video) {
    val pieces = Pieces(torrent.offsets[fileIndexOf(video.path)], video.sizeBytes, torrent.pieceLength)
    val first = pieces.at(0)
    ((first..minOf(first + 3, pieces.last)) + (maxOf(first, pieces.last - 1)..pieces.last)).distinct().forEach { torrent.handle.setPieceDeadline(it, 1_000) }
  }

  private fun nameOf(torrent: Opened) = synchronized(native) { torrent.handle.name }?.takeIf { it.isNotBlank() }

  private fun end() {
    synchronized(native) {
      opened = null
      session?.let { runCatching { it.stop() } }
      session = null
    }
    folders().forEach { it.deleteRecursively() }
  }

  /** Reads one file, and waits for what is not there yet. For one thread. */
  inner class Reader(private val path: String) {
    private val index = fileIndexOf(path)
    private val torrent = synchronized(native) { opened }?.takeIf { it.videos.any { v -> v.path == path || v.subtitles.any { s -> s.path == path } } } ?: throw TorrentException("The torrent is not open any more. Press Back and open it again.")
    private val info = torrent.files.first { it.index == index }
    private val isVideo = torrent.videos.any { it.path == path }
    private val pieces = Pieces(torrent.offsets[index], info.sizeBytes, torrent.pieceLength)
    private var file: RandomAccessFile? = null
    /** The last piece that was asked for urgently. */
    private var askedUpTo = -1
    val size get() = info.sizeBytes

    /** To be called before reading from another [position] on. */
    fun seek(position: Long) {
      // The next episode begins without anybody asking.
      torrent.videos.firstOrNull { it.path == path }?.let(::whyNoRoom)?.let { throw TorrentException(it) }
      ask { seek(it, position) }
    }

    private fun seek(it: TorrentHandle, position: Long) {
      // One video at a time. The others would only take away from it.
      if (isVideo) torrent.wanted.filter { other -> other != index && torrent.videos.any { video -> fileIndexOf(video.path) == other } }.forEach { other ->
        it.filePriority(other, Priority.IGNORE)
        torrent.wanted -= other
      }
      // Only once: it would push aside what is asked for urgently.
      if (torrent.wanted.add(index)) it.filePriority(index, Priority.DEFAULT)
      if (isVideo) {
        it.clearPieceDeadlines()
        it.setSequentialRange(pieces.at(position), pieces.last)
      }
      askedUpTo = pieces.at(position) - 1
      urge(it, position)
    }

    /** Returns how many bytes were read, at least one. [position] is before the end. */
    fun read(position: Long, target: ByteArray, offset: Int, length: Int): Int {
      val piece = pieces.at(position)
      var waits = 0
      while (!ask { it.havePiece(piece) }) try {
        Thread.sleep(80)
        // Another reader may have made something else more urgent in the meantime.
        if (++waits % 25 == 0) ask {
          // After an error, such as a full disk, nothing more would ever come.
          if (it.status().errorCode().isError) throw TorrentException("The download has stopped. This device may have no room left.")
          it.setPieceDeadline(piece, 0)
        }
      } catch (e: InterruptedException) {
        throw InterruptedIOException().apply { initCause(e) }
      }
      ask { urge(it, position) }
      val file = file ?: RandomAccessFile(torrent.folder.resolve(info.path), "r").also { file = it }
      file.seek(position)
      val count = file.read(target, offset, minOf(length.toLong(), pieces.leftInPiece(position)).toInt())
      if (count <= 0) throw IOException("The downloaded part is missing.")
      return count
    }

    fun close() {
      file?.let { runCatching { it.close() } }
      file = null
    }

    /** The pieces from [position] on first, the nearer the sooner. */
    private fun urge(handle: TorrentHandle, position: Long) {
      val from = pieces.at(position)
      val to = pieces.ahead(position)
      for (piece in maxOf(from, askedUpTo + 1)..to) handle.setPieceDeadline(piece, (piece - from + 1) * 400)
      askedUpTo = maxOf(askedUpTo, to)
    }

    private fun <T> ask(question: (TorrentHandle) -> T): T = synchronized(native) {
      if (opened !== torrent || !torrent.handle.isValid) throw TorrentException("The torrent is not open any more. Press Back and open it again.")
      question(torrent.handle)
    }
  }

  private companion object {
    const val TAG = "Torrents"
    /** Those who only take get little. More than this could disturb the download. */
    const val MAX_UPLOAD = 150 * 1024
    const val LOOK_FOR_MS = 180_000L
    const val SPARE_ROOM = 150_000_000L
  }
}

/** Which pieces of a torrent a file is in, that begins [offset] bytes after the start of all files. */
internal class Pieces(private val offset: Long, private val size: Long, private val length: Int) {
  fun at(position: Long) = ((offset + position) / length).toInt()
  val last = at((size - 1).coerceAtLeast(0))
  /** The last piece to have soon for playing on from [position]: enough for a second or two of 4K, and always a few. More
   * would take turns with what is needed right now. The rest follows in order anyway. */
  fun ahead(position: Long) = minOf(last, at(position) + maxOf(4, AHEAD / length))
  fun leftInPiece(position: Long) = minOf(size - position, length - (offset + position) % length)

  private companion object { const val AHEAD = 8 * 1024 * 1024 }
}

internal fun java.io.InputStream.readUpTo(most: Int): ByteArray {
  val out = java.io.ByteArrayOutputStream()
  val buffer = ByteArray(16 * 1024)
  while (out.size() < most) {
    val count = read(buffer, 0, minOf(buffer.size, most - out.size()))
    if (count < 0) break
    out.write(buffer, 0, count)
  }
  return out.toByteArray()
}
