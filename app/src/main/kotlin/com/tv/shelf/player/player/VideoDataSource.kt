package com.tv.shelf.player.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.datasource.TransferListener
import com.hierynomus.smbj.share.File
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.gdrive.DriveTree
import com.tv.shelf.player.gdrive.GoogleDrive
import com.tv.shelf.player.torrent.TorrentDataSource
import com.tv.shelf.player.torrent.Torrents
import com.tv.shelf.player.torrent.isTorrent

/** Reads from the PC, from Google Drive or from a torrent, whichever the address points to. */
@OptIn(UnstableApi::class)
class VideoDataSource(private val pc: SmbDataSource, private val drive: GoogleDrive, private val torrent: TorrentDataSource) : DataSource {
  private val http = DefaultHttpDataSource.Factory().setConnectTimeoutMs(20_000).setReadTimeoutMs(20_000).createDataSource()
  private var active: DataSource = pc

  override fun addTransferListener(listener: TransferListener) {
    pc.addTransferListener(listener)
    http.addTransferListener(listener)
    torrent.addTransferListener(listener)
  }

  override fun open(dataSpec: DataSpec): Long {
    if (dataSpec.uri.scheme == TorrentDataSource.SCHEME) {
      active = torrent
      return torrent.open(dataSpec)
    }
    if (dataSpec.uri.scheme != "https") {
      active = pc
      return pc.open(dataSpec)
    }
    active = http
    // Asked for on every open, because a token lasts an hour and a film can be longer.
    return drive.withToken({ it is InvalidResponseCodeException && it.responseCode == 401 }) { token ->
      http.open(dataSpec.withAdditionalHeaders(mapOf("Authorization" to "Bearer $token")))
    }
  }

  override fun read(buffer: ByteArray, offset: Int, length: Int) = active.read(buffer, offset, length)
  override fun getUri(): Uri? = active.uri
  override fun getResponseHeaders(): Map<String, List<String>> = active.responseHeaders
  override fun close() = active.close()

  class Factory(private val openFile: (share: String, path: String) -> File, private val drive: GoogleDrive, private val torrents: Torrents) : DataSource.Factory {
    override fun createDataSource() = VideoDataSource(SmbDataSource(openFile), drive, TorrentDataSource(torrents))
  }

  companion object {
    /** Where [path], the video itself or one of its subtitles, can be read. */
    fun uri(video: Video, path: String): Uri =
      if (video.isTorrent) TorrentDataSource.uri(path) else if (video.share == DriveTree.SHARE) GoogleDrive.mediaUri(path) else SmbDataSource.uri(video.share, path)
  }
}
