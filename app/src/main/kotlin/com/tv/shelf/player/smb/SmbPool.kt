package com.tv.shelf.player.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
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
import java.io.InterruptedIOException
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
      .build()
  )
  private var session: Session? = null
  private var isClosed = false
  private val shares = mutableMapOf<String, DiskShare>()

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
