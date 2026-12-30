package com.shelf.tv.play.data

/** Where the videos live and how to sign in. */
data class PcConfig(
  val host: String = "",
  val username: String = "",
  val password: String = "",
  /** Comma-separated share names. Blank means "find every shared drive". */
  val shares: String = "",
) {
  val isComplete get() = host.isNotBlank()
  /** Whose library this is: another PC or account has other videos. */
  val owner get() = "$host|$username|$shares"
  /** Windows refuses blank passwords over the network, and repeated tries can lock the account. */
  val needsPassword get() = username.isNotBlank() && password.isEmpty()
  val shareNames get() = shares.split(',').map { it.trim().trim('\\', '/') }.filter { it.isNotEmpty() }

  // Keeps the password out of logs and crash reports.
  override fun toString() = "PcConfig(host=$host, username=$username, shares=$shares)"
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
    else -> "$share\\$path"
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

  fun parentOf(video: Video): Folder? =
    if (videos.any { it.id == video.id }) this else folders.firstNotNullOfOrNull { it.parentOf(video) }
}

/** One shared drive and its Downloads folder. */
data class Drive(val share: String, val downloads: Folder) {
  /** `D:` for shares named D or D$, otherwise the share name. */
  val label: String = driveLetter(share)?.let { "$it:" } ?: share
}

/** The drive letter a share stands for, if its name is one (`D`, `d$`). */
fun driveLetter(share: String): Char? =
  share.removeSuffix("$").singleOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' }
