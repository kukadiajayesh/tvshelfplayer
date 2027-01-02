package com.tv.shelf.player.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msdtyp.FileTime
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import com.rapid7.helper.smbj.io.SMB2Exception
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.driveLetter
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumSet
import java.util.concurrent.TimeUnit

data class RemoteEntry(
  val name: String,
  val isDirectory: Boolean,
  val sizeBytes: Long,
  val modifiedMillis: Long,
  val isHidden: Boolean = false,
  /** Leads to another place. */
  val isLink: Boolean = false,
)

/** The few SMB operations the app needs. An interface so the scanner can be tested without a PC. */
interface RemoteFiles {
  fun shareNames(): List<String>
  fun list(share: String, path: String): List<RemoteEntry>
}

/** Lists what [files] has under the names that [PcShare] gives the shares of this PC. */
class FilesOfPc(private val pcId: String, private val files: RemoteFiles) : RemoteFiles {
  override fun shareNames() = files.shareNames().map { PcShare.of(pcId, it) }
  override fun list(share: String, path: String) = files.list(PcShare.name(share), path)
}

/**
 * One signed-in connection to the PC, shared by scanning, thumbnails and playback.
 * It reconnects by itself, because PCs sleep and Wi-Fi drops. All calls block.
 */
class SmbPool(private val config: PcConfig) : RemoteFiles, ErasableFiles, Closeable {
  private val client = SMBClient(
    SmbConfig.builder()
      .withTimeout(20, TimeUnit.SECONDS)
      .withReadBufferSize(MAX_READ)
      .withSecurityProvider(FastSecurity())
      .build()
  )
  private var session: Session? = null
  private var isClosed = false
  private val shares = mutableMapOf<String, DiskShare>()

  /** Only says whether the PC lets this account in. Windows may lock an account that is refused several times in a row. */
  fun signIn() { withReconnect { session() } }

  /** What [shareNames] found last. */
  @Volatile private var known: List<String>? = null

  /** Without asking the PC again, if it has answered before. */
  fun knownShareNames() = known ?: shareNames()

  override fun shareNames(): List<String> {
    config.shareNames.takeIf { it.isNotEmpty() }?.let { return it }
    val shares = withReconnect {
      ServerService(SMBTransportFactories.SRVSVC.getTransport(session())).shares1
    }
    return pickDriveShares(shares.filter { it.type and SHARE_KIND_MASK == SHARE_KIND_DISK }.map { it.netName.trimEnd('\u0000') }).also { known = it }
  }

  // Links can loop back to a parent folder; system entries are never the user's videos.
  override fun list(share: String, path: String): List<RemoteEntry> = entries(share, path) { !it.has(FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT) && !it.has(FileAttributes.FILE_ATTRIBUTE_SYSTEM) }

  override fun listAll(share: String, path: String): List<RemoteEntry> = entries(share, path) { true }

  // Asked again after a lost connection they may find it gone already, see Eraser.
  override fun deleteFile(share: String, path: String) = withReconnect { diskShare(share).rm(path) }
  override fun deleteEmptyFolder(share: String, path: String) = withReconnect { diskShare(share).rmdir(path, false) }

  /** With links and hidden files, but without what belongs to Windows itself. */
  fun browse(share: String, path: String): List<RemoteEntry> = entries(share, path) { !it.has(FileAttributes.FILE_ATTRIBUTE_SYSTEM) }

  fun find(share: String, path: String): RemoteEntry? = try {
    withReconnect {
      val info = diskShare(share).getFileInformation(path)
      val attributes = info.basicInformation.fileAttributes
      RemoteEntry(
        path.substringAfterLast('\\'), info.standardInformation.isDirectory, info.standardInformation.endOfFile, info.basicInformation.lastWriteTime.toEpochMillis(),
        attributes.has(FileAttributes.FILE_ATTRIBUTE_HIDDEN), attributes.has(FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT),
      )
    }
  } catch (e: IOException) {
    if (e.apiStatus() in GONE) null else throw e
  }

  /** How many bytes are free for this account, and how many there are. */
  fun room(share: String): Pair<Long, Long> = withReconnect { diskShare(share).shareInformation.let { it.callerFreeSpace to it.totalSpace } }

  fun createFolder(share: String, path: String) = withReconnect { diskShare(share).mkdir(path) }

  fun rename(share: String, from: String, to: String, replaces: Boolean) = withReconnect {
    diskShare(share).open(from, EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)
      .use { it.rename(to, replaces) }
  }

  fun setTime(share: String, path: String, modifiedMillis: Long) {
    val keep = FileBasicInformation.DONT_SET
    // Not worth an error: the file itself is fine.
    runCatching { diskShare(share).setFileInformation(path, FileBasicInformation(keep, keep, FileTime.ofEpochMillis(modifiedMillis), keep, 0)) }
  }

  /**
   * Lets the PC copy a file by itself, also from one drive to another. Where it cannot, everything goes over the network twice.
   * The library can only do this within one share, so the two requests for it are made here: MS-SMB2, 2.2.31.1 and 2.2.32.
   */
  fun copy(fromShare: String, from: String, toShare: String, to: String, onBytes: (Long) -> Unit) {
    var time = 0L
    open(fromShare, from).use { source ->
      val info = source.fileInformation
      time = info.basicInformation.lastWriteTime.toEpochMillis()
      val size = info.standardInformation.endOfFile
      openNew(toShare, to).use { target ->
        var at = 0L
        /** Null once the PC turned out not to do it. */
        var key = if (size == 0L) null else try {
          source.ioctl(GET_COPY_KEY, true, ByteArray(0), 0, 0).copyOf(KEY_SIZE)
        } catch (_: SMBApiException) {
          null
        }
        val buffer by lazy { ByteArray(MAX_READ) }
        while (at < size) {
          var count = minOf(COPY_PIECE, size - at)
          if (key != null) try {
            val request = copyRequest(key, at, count)
            target.ioctl(COPY_BY_KEY, true, request, 0, request.size)
          } catch (e: SMBApiException) {
            // Only at the start. Later it is something else, such as a full drive.
            if (at > 0 || e.status == NtStatus.STATUS_DISK_FULL) throw e
            key = null
          }
          if (key == null) {
            count = source.read(buffer, at, 0, buffer.size).toLong()
            if (count <= 0) throw IOException("$from ended early")
            target.write(buffer, at, 0, count.toInt())
          }
          at += count
          onBytes(count)
        }
      }
    }
    setTime(toShare, to, time)
  }

  fun read(share: String, path: String): InputStream {
    val file = open(share, path)
    return object : InputStream() {
      private var at = 0L
      private val one = ByteArray(1)
      override fun read() = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
      override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val count = translated { file.read(bytes, at, offset, length) }
        if (count > 0) at += count
        return if (count <= 0) -1 else count
      }
      // The connection may already be gone, which closed the file for us.
      override fun close() { runCatching { file.closeSilently() } }
    }
  }

  /** A file that was not there before, open for writing. */
  class NewFile(private val file: File) : Closeable {
    fun write(bytes: ByteArray, count: Int, at: Long) {
      var done = 0
      while (done < count) done += file.write(bytes, at + done, done, count - done).toInt()
    }
    fun cutAt(size: Long) = file.setLength(size)
    override fun close() = file.close()
  }
  fun create(share: String, path: String) = NewFile(openNew(share, path))

  // Windows only copies by itself into a file that may be read too.
  private fun openNew(share: String, path: String): File = withReconnect {
    diskShare(share).openFile(path, EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE), null, EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ), SMB2CreateDisposition.FILE_CREATE, null)
  }

  private inline fun <T> translated(block: () -> T): T = try {
    block()
  } catch (e: Exception) {
    e.rethrowIfInterrupted()
    throw e.asIOException()
  }

  private fun entries(share: String, path: String, isWanted: (attributes: Long) -> Boolean): List<RemoteEntry> = withReconnect {
    diskShare(share).list(path)
      .filter { it.fileName != "." && it.fileName != ".." && isWanted(it.fileAttributes) }
      .map {
        RemoteEntry(
          name = it.fileName,
          isDirectory = it.fileAttributes.has(FileAttributes.FILE_ATTRIBUTE_DIRECTORY),
          sizeBytes = it.endOfFile,
          modifiedMillis = it.lastWriteTime.toEpochMillis(),
          isHidden = it.fileAttributes.has(FileAttributes.FILE_ATTRIBUTE_HIDDEN),
          isLink = it.fileAttributes.has(FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT),
        )
      }
  }

  fun open(share: String, path: String): File = withReconnect {
    diskShare(share).openFile(
      path,
      EnumSet.of(AccessMask.GENERIC_READ),
      null,
      // Let the PC keep writing, renaming or deleting the file while the TV has it open.
      SMB2ShareAccess.ALL,
      SMB2CreateDisposition.FILE_OPEN,
      null,
    )
  }

  @Synchronized
  private fun session(): Session {
    // The PC was removed or changed while something still wanted to read from it.
    if (isClosed) throw IOException("This connection is closed")
    session?.takeIf { it.connection.isConnected }?.let { return it }
    disconnect()
    // Accepts `address` or `address:port`.
    val host = config.host.trim()
    val connection = client.connect(host.substringBefore(':'), host.substringAfter(':', "").toIntOrNull() ?: SMBClient.DEFAULT_PORT)
    return try {
      connection.authenticate(credentials()).also { session = it }
    } catch (e: Exception) {
      // The client would hand out this connection again, and after a refused sign-in it no longer works.
      runCatching { connection.close(true) }
      throw e
    }
  }

  @Synchronized
  private fun diskShare(name: String): DiskShare {
    val session = session()
    shares[name]?.takeIf { it.isConnected }?.let { return it }
    val share = session.connectShare(name) as? DiskShare ?: throw IOException("$name is not a drive")
    return share.also { shares[name] = it }
  }

  private fun credentials(): AuthenticationContext {
    val user = config.username.trim()
    if (user.isEmpty()) return AuthenticationContext.guest()
    val domain = user.substringBefore('\\', "")
    return AuthenticationContext(user.substringAfter('\\'), config.password.toCharArray(), domain)
  }

  /** Runs [block]; if the connection turns out to be dead, connects again and retries once. */
  private fun <T> withReconnect(block: () -> T): T {
    val before = synchronized(this) { session }
    try {
      return block()
    } catch (e: Exception) {
      e.rethrowIfInterrupted()
      // The PC answered, so the connection is fine and asking again would not help.
      if (e.apiStatus() != null && e.apiStatus() !in LOST_SESSION) throw e.asIOException()
      // Another thread may have reconnected already; leave its new session alone.
      synchronized(this) { if (session === before || session?.connection?.isConnected != true) disconnect() }
    }
    try {
      return block()
    } catch (e: Exception) {
      e.rethrowIfInterrupted()
      throw e.asIOException()
    }
  }

  @Synchronized
  private fun disconnect() {
    shares.clear()
    val old = session ?: return
    session = null
    // Force: a polite logoff would wait for a PC that may be gone.
    runCatching { old.connection.close(true) }
  }

  override fun close() {
    synchronized(this) { isClosed = true }
    disconnect()
    runCatching { client.close() }
  }

  companion object {
    const val MAX_READ = 1024 * 1024
    /** Small enough that the viewer sees it going on, and can stop it. */
    private const val COPY_PIECE = 16L * 1024 * 1024
    /** No server has to take more than 16 pieces of this size at once. */
    private const val COPY_CHUNK = 1024 * 1024L
    private const val GET_COPY_KEY = 0x00140078
    private const val COPY_BY_KEY = 0x001440F2
    private const val KEY_SIZE = 24

    /** Asks for [count] bytes of the file with that [key], from [at] on and to the same place in the new one. */
    private fun copyRequest(key: ByteArray, at: Long, count: Long): ByteArray {
      val chunks = ((count + COPY_CHUNK - 1) / COPY_CHUNK).toInt()
      return ByteBuffer.allocate(KEY_SIZE + 8 + chunks * 24).order(ByteOrder.LITTLE_ENDIAN).apply {
        put(key)
        putInt(chunks).putInt(0)
        repeat(chunks) {
          val from = it * COPY_CHUNK
          putLong(at + from).putLong(at + from).putInt(minOf(COPY_CHUNK, count - from).toInt()).putInt(0)
        }
      }.array()
    }
    private val GONE = setOf(NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NO_SUCH_FILE)
    private const val SHARE_KIND_MASK = 0xFFFF
    private const val SHARE_KIND_DISK = 0
    private val LOST_SESSION = setOf(
      NtStatus.STATUS_NETWORK_NAME_DELETED,
      NtStatus.STATUS_USER_SESSION_DELETED,
      NtStatus.STATUS_NETWORK_SESSION_EXPIRED,
    )

    /**
     * Keeps normal shares and hidden whole-drive shares (`D$`), and drops other hidden ones
     * such as `ADMIN$`. When a drive is shared both as `D` and `D$`, only `D` is kept.
     */
    fun pickDriveShares(names: List<String>): List<String> {
      val visible = names.filterNot { it.endsWith("$") }
      val letters = visible.mapNotNull(::driveLetter).toSet()
      val hiddenDrives = names.filter { it.endsWith("$") && driveLetter(it).let { l -> l != null && l !in letters } }
      return (visible + hiddenDrives).distinct().sortedBy { it.lowercase() }
    }
  }
}

private fun Long.has(attribute: FileAttributes) = this and attribute.value != 0L

internal fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) { it.cause }.take(20)

/** The PC's own answer, or null when it never answered. The share-listing library has its own exception type. */
internal fun Throwable.apiStatus(): NtStatus? = causes().firstNotNullOfOrNull {
  when (it) {
    is SMBApiException -> it.status
    is SMB2Exception -> it.status
    else -> null
  }
}

/** ExoPlayer stops a load by interrupting its thread. That is not a connection failure. */
internal fun Throwable.rethrowIfInterrupted() {
  if (Thread.currentThread().isInterrupted || causes().any { it is InterruptedException || it is InterruptedIOException && it !is java.net.SocketTimeoutException }) {
    throw InterruptedIOException().also { it.initCause(this) }
  }
}

internal fun Throwable.asIOException(): IOException = this as? IOException ?: IOException(message, this)
