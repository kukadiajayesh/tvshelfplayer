package com.harvi.pcvideos.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.harvi.pcvideos.smb.SmbPool
import com.harvi.pcvideos.smb.asIOException
import com.harvi.pcvideos.smb.rethrowIfInterrupted
import com.hierynomus.smbj.share.File

/** Lets ExoPlayer read `pc://share/path` straight from the PC. Used for videos and subtitle files. */
@OptIn(UnstableApi::class)
class SmbDataSource(private val smb: SmbPool) : BaseDataSource(/* isNetwork = */ true) {
  private var uri: Uri? = null
  private var file: File? = null
  private var filePosition = 0L
  private var remaining = 0L
  private var opened = false

  // ExoPlayer asks for a few KB at a time. Reading ahead turns that into few, large requests.
  private var buffer = ByteArray(0)
  private var bufferOffset = 0
  private var bufferEnd = 0
  private var nextReadSize = FIRST_READ

  override fun open(dataSpec: DataSpec): Long = translateErrors {
    transferInitializing(dataSpec)
    uri = dataSpec.uri
    val file = smb.open(dataSpec.uri.share, dataSpec.uri.sharePath).also { file = it }
    val size = file.fileInformation.standardInformation.endOfFile
    if (dataSpec.position > size) {
      throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
    }
    filePosition = dataSpec.position
    remaining = size - dataSpec.position
    if (dataSpec.length != C.LENGTH_UNSET.toLong()) remaining = minOf(remaining, dataSpec.length)
    bufferOffset = 0
    bufferEnd = 0
    nextReadSize = FIRST_READ
    opened = true
    transferStarted(dataSpec)
    remaining
  }

  override fun read(target: ByteArray, offset: Int, length: Int): Int {
    if (length == 0) return 0
    if (remaining == 0L) return C.RESULT_END_OF_INPUT
    if (bufferOffset == bufferEnd && !fill()) return C.RESULT_END_OF_INPUT
    val count = minOf(length.toLong(), (bufferEnd - bufferOffset).toLong(), remaining).toInt()
    buffer.copyInto(target, offset, bufferOffset, bufferOffset + count)
    bufferOffset += count
    remaining -= count
    bytesTransferred(count)
    return count
  }

  /** Loads the next stretch of the file. Starts small so seeking stays quick, then grows. */
  private fun fill(): Boolean = translateErrors {
    val size = minOf(nextReadSize.toLong(), remaining).toInt()
    if (buffer.size < size) buffer = ByteArray(nextReadSize)
    val count = file!!.read(buffer, filePosition, 0, size)
    bufferOffset = 0
    bufferEnd = maxOf(count, 0)
    filePosition += bufferEnd
    nextReadSize = minOf(nextReadSize * 2, SmbPool.MAX_READ)
    count > 0
  }

  override fun getUri(): Uri? = uri

  override fun close() {
    uri = null
    // The connection may already be gone, which closed the file for us.
    file?.let { runCatching { it.closeSilently() } }
    file = null
    if (opened) {
      opened = false
      transferEnded()
    }
  }

  private inline fun <T> translateErrors(block: () -> T): T =
    try {
      block()
    } catch (e: Exception) {
      e.rethrowIfInterrupted()
      throw e.asIOException()
    }

  class Factory(private val smb: () -> SmbPool) : DataSource.Factory {
    override fun createDataSource() = SmbDataSource(smb())
  }

  companion object {
    private const val FIRST_READ = 128 * 1024

    fun uri(share: String, path: String): Uri = Uri.Builder().scheme("pc").authority("files")
      .appendPath(share)
      .apply { path.split('\\').forEach(::appendPath) }
      .build()

    private val Uri.share get() = pathSegments.first()
    private val Uri.sharePath get() = pathSegments.drop(1).joinToString("\\")
  }
}
