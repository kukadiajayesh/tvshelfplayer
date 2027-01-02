package com.tv.shelf.player.photos

import com.tv.shelf.player.data.PcShare
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

/**
 * The albums that were found on the PCs the last time, so that the gallery can show them at once and look for changes
 * afterwards. Losing the file costs nothing but that head start, so any problem with it just means "nothing saved".
 */
class SavedAlbums(private val file: File) {
  /** [owners] says for each PC, by its id, whose photos these are. Another address or account has other ones. */
  @Synchronized
  fun save(albums: List<Album>, owners: Map<String, String>) {
    val partial = File(file.path + ".part")
    try {
      DataOutputStream(partial.outputStream().buffered()).use { out ->
        val known = albums.filter { PcShare.pcId(it.share) in owners }
        out.writeInt(VERSION)
        out.writeInt(known.size)
        known.forEach { album ->
          out.writeUTF(owners.getValue(PcShare.pcId(album.share)))
          out.writeUTF(album.share)
          out.writeUTF(album.path)
          out.writeUTF(album.name)
          out.writeInt(album.photos.size)
          album.photos.forEach {
            // They are all right in the folder of the album.
            out.writeUTF(it.path.substringAfterLast('\\'))
            out.writeLong(it.sizeBytes)
            out.writeLong(it.modifiedMillis)
          }
        }
      }
      if (!partial.renameTo(file)) partial.delete()
    } catch (_: IOException) {
      partial.delete()
    }
  }

  /** Only those of the PCs in [owners]. */
  @Synchronized
  fun load(owners: Map<String, String>): List<Album> = try {
    DataInputStream(file.inputStream().buffered()).use { input ->
      if (input.readInt() != VERSION) return emptyList()
      buildList {
        repeat(input.readInt()) {
          val owner = input.readUTF()
          val share = input.readUTF()
          val path = input.readUTF()
          val name = input.readUTF()
          val photos = buildList {
            repeat(input.readInt()) { add(Photo(share, input.readUTF().let { if (path.isEmpty()) it else "$path\\$it" }, input.readLong(), input.readLong())) }
          }
          if (photos.isNotEmpty() && owners[PcShare.pcId(share)] == owner) add(Album(share, path, name, photos))
        }
      }
    }
  } catch (_: IOException) {
    emptyList()
  }

  private companion object {
    /** Raise it whenever the layout above changes. */
    const val VERSION = 1
  }
}
