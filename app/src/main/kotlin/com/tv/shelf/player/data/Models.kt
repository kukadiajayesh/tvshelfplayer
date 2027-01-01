package com.tv.shelf.player.data

import com.tv.shelf.player.smb.Doomed

/** One PC: where the videos live and how to sign in. */
data class PcConfig(
  val host: String = "",
  val username: String = "",
  val password: String = "",
  /** Comma-separated share names. Blank means "find every shared drive". */
  val shares: String = "",
  /** What the viewer calls this PC. */
  val name: String = "",
  /** Tells the PCs apart for good, also after a change of address. Empty for the first one. */
  val id: String = "",
) {
  val label get() = name.ifBlank { host }
  val isComplete get() = host.isNotBlank()
  /** Whose library this is: another PC or account has other videos. */
  val owner get() = (if (id.isEmpty()) "" else "$id|") + "$host|$username|$shares"
  /** Windows refuses blank passwords over the network, and repeated tries can lock the account. */
  val needsPassword get() = username.isNotBlank() && password.isEmpty()
  val shareNames get() = shares.split(',').map { it.trim().trim('\\', '/') }.filter { it.isNotEmpty() }

  fun isSameAccount(other: PcConfig) = host.equals(other.host, ignoreCase = true) && username.equals(other.username, ignoreCase = true)
  /** As another device of the viewer has changed it. A password only goes to the PC and the account it was typed for. */
  fun changedTo(new: PcConfig) = new.copy(id = id, password = if (isSameAccount(new)) password else "")

  // Keeps the password out of logs and crash reports.
  override fun toString() = "PcConfig(id=$id, host=$host, username=$username, shares=$shares)"
}

/**
 * Shares of all PCs in one list: `H` is on the first PC, `pc2:H` on the one with the id `pc2`.
 * A real share name cannot contain a colon.
 */
object PcShare {
  fun of(pcId: String, share: String) = if (pcId.isEmpty()) share else "$pcId:$share"
  fun pcId(share: String) = share.substringBefore(':', "")
  fun name(share: String) = share.substringAfter(':')
}

data class Video(
  val share: String,
  /** Path inside the share, with backslashes, e.g. `Downloads\Film\film.mkv`. */
  val path: String,
  val title: VideoTitle,
  val sizeBytes: Long,
  val modifiedMillis: Long,
  val subtitles: List<Subtitle> = emptyList(),
  /** A ready-made still. Only Google Drive has these. */
  val thumbnailUrl: String? = null,
) {
  val id get() = "$share\\$path"
  val directory get() = path.substringBeforeLast('\\', "")
  /** Where the file is, as Windows writes it: `H:\Downloads\Film\film.mkv`. Null on Google Drive, which has no paths. */
  val realPath: String? get() = when {
    isOnGoogleDrive -> null
    driveLetter(share) != null -> "${driveLetter(share)}:\\$path"
    else -> "${PcShare.name(share)}\\$path"
  }
}

data class Subtitle(val path: String, val label: String)

data class Folder(
  val share: String,
  val path: String,
  val name: String,
  val folders: List<Folder>,
  val videos: List<Video>,
) {
  val id get() = "$share\\$path"
  val videoCount: Int get() = videos.size + folders.sumOf { it.videoCount }

  fun allVideos(): Sequence<Video> = videos.asSequence() + folders.asSequence().flatMap { it.allVideos() }

  fun find(id: String): Folder? =
    if (this.id == id) this else folders.firstNotNullOfOrNull { it.find(id) }

  /** What is left after deleting [doomed]. Folders without any video are not shown, as after a scan. */
  fun without(doomed: Doomed): Folder {
    val gone = (doomed.files.map { it.path } + doomed.folders).toSet()
    return copy(
      folders = folders.filter { it.path !in gone }.map { it.without(doomed) }.filter { it.videoCount > 0 },
      videos = videos.filter { it.path !in gone },
    )
  }

  fun parentOf(video: Video): Folder? =
    if (videos.any { it.id == video.id }) this else folders.firstNotNullOfOrNull { it.parentOf(video) }
}

/** One shared drive and its Downloads folder. */
data class Drive(val share: String, val downloads: Folder) {
  /** `D:` for shares named D or D$, otherwise the share name. */
  val label: String = driveLetter(share)?.let { "$it:" } ?: PcShare.name(share)
}

/** The drive letter a share stands for, if its name is one (`D`, `d$`). */
fun driveLetter(share: String): Char? =
  PcShare.name(share).removeSuffix("$").singleOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' }
