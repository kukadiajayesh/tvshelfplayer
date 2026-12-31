package com.tv.shelf.player.data

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

/**
 * What the last scan found, so the app can show it at once and look for changes afterwards.
 * Losing the file costs nothing but that head start, so any problem with it just means "nothing saved".
 */
class SavedLibrary(private val file: File) {
  /** [owner] says whose library this is; [load] returns nothing for anybody else's. */
  @Synchronized
  fun save(owner: String, drives: List<Drive>) {
    val partial = File(file.path + ".part")
    try {
      DataOutputStream(partial.outputStream().buffered()).use { out ->
        out.writeInt(VERSION)
        out.writeUTF(owner)
        out.writeList(drives) {
          writeUTF(it.share)
          writeFolder(it.downloads)
        }
      }
      if (!partial.renameTo(file)) partial.delete()
    } catch (_: IOException) {
      partial.delete()
    }
  }

  @Synchronized
  fun load(owner: String): List<Drive> = try {
    DataInputStream(file.inputStream().buffered()).use { input ->
      if (input.readInt() != VERSION || input.readUTF() != owner) emptyList()
      else input.readList { Drive(readUTF(), readFolder()) }
    }
  } catch (_: IOException) {
    emptyList()
  }

  @Synchronized
  fun clear() {
    file.delete()
  }

  private fun DataOutputStream.writeFolder(folder: Folder) {
    writeUTF(folder.share)
    writeUTF(folder.path)
    writeUTF(folder.name)
    writeList(folder.folders) { writeFolder(it) }
    writeList(folder.videos) { writeVideo(it) }
  }

  private fun DataInputStream.readFolder(): Folder =
    Folder(readUTF(), readUTF(), readUTF(), readList { readFolder() }, readList { readVideo() })

  private fun DataOutputStream.writeVideo(video: Video) {
    writeUTF(video.share)
    writeUTF(video.path)
    writeUTF(video.title.name)
    writeOptional(video.title.quality)
    writeLong(video.sizeBytes)
    writeLong(video.modifiedMillis)
    writeList(video.subtitles) {
      writeUTF(it.path)
      writeUTF(it.label)
    }
    writeOptional(video.thumbnailUrl)
  }

  private fun DataInputStream.readVideo() = Video(
    share = readUTF(),
    path = readUTF(),
    title = VideoTitle(readUTF(), readOptional()),
    sizeBytes = readLong(),
    modifiedMillis = readLong(),
    subtitles = readList { Subtitle(readUTF(), readUTF()) },
    thumbnailUrl = readOptional(),
  )

  private fun DataOutputStream.writeOptional(value: String?) {
    writeBoolean(value != null)
    if (value != null) writeUTF(value)
  }

  private fun DataInputStream.readOptional(): String? = if (readBoolean()) readUTF() else null

  private fun <T> DataOutputStream.writeList(list: List<T>, write: DataOutputStream.(T) -> Unit) {
    writeInt(list.size)
    list.forEach { write(it) }
  }

  private fun <T> DataInputStream.readList(readItem: DataInputStream.() -> T): List<T> {
    val size = readInt()
    if (size < 0) throw IOException("Damaged file")
    // Not sized up front: a damaged file could ask for gigabytes.
    return buildList { repeat(size) { add(readItem()) } }
  }

  private companion object {
    /** Raise it whenever the layout below changes. */
    const val VERSION = 1
  }
}
