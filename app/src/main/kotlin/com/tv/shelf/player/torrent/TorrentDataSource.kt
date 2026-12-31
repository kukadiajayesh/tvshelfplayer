package com.tv.shelf.player.torrent

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec

/** Lets ExoPlayer read `torrent://files/path` while it is still being downloaded. Waits for what is not there yet. */
@OptIn(UnstableApi::class)
class TorrentDataSource(private val torrents: Torrents) : BaseDataSource(/* isNetwork = */ true) {
  private var uri: Uri? = null
  private var reader: Torrents.Reader? = null
  private var position = 0L
  private var remaining = 0L
  private var opened = false

  override fun open(dataSpec: DataSpec): Long {
    transferInitializing(dataSpec)
    uri = dataSpec.uri
    val reader = torrents.Reader(dataSpec.uri.pathSegments.joinToString("\\")).also { reader = it }
    if (dataSpec.position > reader.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
    position = dataSpec.position
    remaining = reader.size - position
    if (dataSpec.length != C.LENGTH_UNSET.toLong()) remaining = minOf(remaining, dataSpec.length)
    if (remaining > 0) reader.seek(position)
    opened = true
    transferStarted(dataSpec)
    return remaining
  }

  override fun read(target: ByteArray, offset: Int, length: Int): Int {
    if (length == 0) return 0
    if (remaining == 0L) return C.RESULT_END_OF_INPUT
    val count = reader!!.read(position, target, offset, minOf(length.toLong(), remaining).toInt())
    position += count
    remaining -= count
    bytesTransferred(count)
    return count
  }

  override fun getUri(): Uri? = uri

  override fun close() {
    uri = null
    reader?.close()
    reader = null
    if (opened) {
      opened = false
      transferEnded()
    }
  }

  companion object {
    const val SCHEME = "torrent"
    fun uri(path: String): Uri = Uri.Builder().scheme(SCHEME).authority("files").apply { path.split('\\').forEach(::appendPath) }.build()
  }
}
