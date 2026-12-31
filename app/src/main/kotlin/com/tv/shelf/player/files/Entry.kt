package com.tv.shelf.player.files

import com.tv.shelf.player.data.NaturalOrder
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.Subtitle
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.data.driveLetter
import com.tv.shelf.player.smb.DownloadsScanner
import com.tv.shelf.player.smb.RemoteEntry
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** What something is, which decides how it is opened. */
enum class Kind(val label: String) {
  Folder("Folder"), Video("Video"), Sound("Sound"), Photo("Photo"), Text("Text"), Torrent("Torrent"), Archive("Archive"), Document("Document"), Other("File")
}

/** One file or folder on a PC. [share] tells which PC, see [PcShare], and [path] has backslashes and is empty for the drive itself. */
data class Entry(
  val share: String, val path: String, val isFolder: Boolean, val sizeBytes: Long = 0, val modifiedMillis: Long = 0,
  val isHidden: Boolean = false,
  /** Leads to another place. */
  val isLink: Boolean = false,
) {
  val id get() = "$share\\$path"
  val name get() = path.substringAfterLast('\\').ifEmpty { driveName(share) }
  /** The path of the folder it is in. */
  val folder get() = path.substringBeforeLast('\\', "")
  val extension get() = if (isFolder) "" else extensionOf(path)
  /** Where it is, as Windows writes it. */
  val place get() = "${driveName(share)}\\$path".trimEnd('\\')

  val kind: Kind by lazy(LazyThreadSafetyMode.PUBLICATION) {
    when {
      isFolder -> Kind.Folder
      extension in DownloadsScanner.VIDEO_EXTENSIONS -> if (DownloadsScanner.isCode(name, sizeBytes)) Kind.Text else Kind.Video
      extension in SOUND -> Kind.Sound
      extension in PHOTO -> Kind.Photo
      extension == "torrent" -> Kind.Torrent
      extension in TEXT || extension in DownloadsScanner.SUBTITLE_EXTENSIONS -> Kind.Text
      extension in ARCHIVE -> Kind.Archive
      extension in DOCUMENT -> Kind.Document
      else -> Kind.Other
    }
  }

  /** What Windows itself needs. Without it the PC may not start any more, so the app only looks at it. */
  val isProtected: Boolean get() {
    if (path.isEmpty()) return true
    // Only a whole drive has these. Elsewhere a folder may be called the same.
    if (driveLetter(share) == null) return false
    val parts = path.lowercase().split('\\')
    return parts[0] in SYSTEM || parts[0] == "users" && parts.size < 3
  }

  companion object {
    private val SOUND = setOf("mp3", "m4a", "m4b", "aac", "flac", "ogg", "oga", "opus", "wav", "mka", "amr", "ac3", "eac3")
    private val PHOTO = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
    private val TEXT = setOf(
      "txt", "nfo", "log", "md", "json", "xml", "csv", "tsv", "ini", "cfg", "conf", "yaml", "yml", "toml", "properties", "bat", "cmd", "ps1", "sh", "py", "js", "kt", "java", "c", "h", "cpp", "cs",
      "html", "htm", "css", "sql", "url", "m3u", "m3u8", "cue", "reg",
    )
    private val ARCHIVE = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso")
    private val DOCUMENT = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf", "epub", "mobi")
    private val SYSTEM = setOf("windows", "program files", "program files (x86)", "programdata", "recovery", "boot", "efi", "\$recycle.bin", "system volume information", "\$windows.~bt", "\$windows.~ws", "perflogs")

    fun of(share: String, folder: String, entry: RemoteEntry) =
      Entry(share, childOf(folder, entry.name), entry.isDirectory, entry.sizeBytes, entry.modifiedMillis, entry.isHidden || entry.name.startsWith('.'), entry.isLink)

    fun drive(share: String) = Entry(share, "", isFolder = true)
    /** From [Entry.id] of a folder. */
    fun folderOf(id: String) = Entry(id.substringBefore('\\'), id.substringAfter('\\', ""), isFolder = true)
  }
}

fun childOf(folder: String, name: String) = if (folder.isEmpty()) name else "$folder\\$name"
fun extensionOf(name: String) = name.substringAfterLast('\\').substringAfterLast('.', "").lowercase()
/** `D:` for a whole drive, otherwise what the PC calls the share. */
fun driveName(share: String) = driveLetter(share)?.let { "$it:" } ?: PcShare.name(share)

/** Windows does not tell upper from lower case. */
fun samePath(a: String, b: String) = a.equals(b, ignoreCase = true)
/** Whether [path] is [folder] itself or somewhere in it. */
fun isWithin(folder: String, path: String) = folder.isEmpty() || samePath(folder, path) || path.startsWith("$folder\\", ignoreCase = true)

enum class Order(val label: String, val up: String, val down: String) {
  Name("Name", "A to Z", "Z to A"), Date("Date", "Oldest first", "Newest first"), Size("Size", "Smallest first", "Largest first"), Kind("Kind", "A to Z", "Z to A");

  /** Folders always come first. */
  fun sort(entries: List<Entry>, isDown: Boolean): List<Entry> {
    val name = compareBy<Entry, String>(NaturalOrder) { it.name }
    val order: Comparator<Entry> = when (this) {
      Name -> name
      Date -> compareBy { it.modifiedMillis }
      Size -> compareBy { it.sizeBytes }
      Kind -> compareBy<Entry> { it.kind.label }.thenBy { it.extension }
    }
    return entries.sortedWith(compareByDescending<Entry> { it.isFolder }.then(if (isDown) order.reversed() else order).then(name))
  }
}

/** Null if Windows takes [name] for a file or folder, or else what is wrong with it. */
fun whyNotName(name: String): String? {
  val wrong = name.firstOrNull { it in "<>:\"/\\|?*" || it < ' ' }
  return when {
    name.isBlank() -> "Type a name first."
    wrong != null -> if (wrong < ' ') "This name has a character that Windows does not allow." else "Windows does not allow “$wrong” in a name."
    name.endsWith('.') || name.endsWith(' ') -> "Windows does not allow a name that ends with a dot or a space."
    name.length > 255 -> "This name is too long."
    reserved.matches(name.substringBefore('.').trim()) -> "Windows keeps the name “${name.substringBefore('.').trim()}” for itself."
    else -> null
  }
}
private val reserved = Regex("con|prn|aux|nul|com[1-9]|lpt[1-9]", RegexOption.IGNORE_CASE)

/** [name], or with a number like "Film (2).mkv" if [isTaken]. */
fun freeName(name: String, isFolder: Boolean, isTaken: (String) -> Boolean): String {
  if (!isTaken(name)) return name
  val dot = if (isFolder) -1 else name.lastIndexOf('.')
  val (base, end) = if (dot <= 0) name to "" else name.take(dot) to name.drop(dot)
  return generateSequence(2) { it + 1 }.map { "$base ($it)$end" }.first { !isTaken(it) }
}

/** The videos among [entries], which are everything in one folder, with their subtitles. */
fun videosIn(entries: List<Entry>): List<Video> {
  val videos = entries.filter { it.kind == Kind.Video }
  val subtitles = entries.filter { it.extension in DownloadsScanner.SUBTITLE_EXTENSIONS && !it.isFolder }
  return videos.map { video ->
    Video(
      video.share, video.path, VideoTitle.parse(video.name), video.sizeBytes, video.modifiedMillis,
      subtitles.filter { DownloadsScanner.ownsSubtitle(video.name, it.name, isOnlyVideo = videos.size == 1) }.map { Subtitle(it.path, DownloadsScanner.subtitleLabel(it.name, video.name)) },
    )
  }
}

/** The music among [entries], in a form that the player knows. */
fun soundsIn(entries: List<Entry>): List<Video> =
  entries.filter { it.kind == Kind.Sound }.map { Video(it.share, it.path, VideoTitle(it.name.substringBeforeLast('.'), null), it.sizeBytes, it.modifiedMillis) }

val Video.isSound get() = Entry(share, path, isFolder = false, sizeBytes).kind == Kind.Sound

/** How many of [bytes] there are without a last letter that has been cut in two. In UTF-8 the first byte of a letter tells how many it has. */
private fun wholeLetters(bytes: ByteArray): Int {
  val last = (bytes.lastIndex downTo maxOf(0, bytes.size - 4)).firstOrNull { bytes[it].toInt() and 0xC0 != 0x80 } ?: return bytes.size
  val first = bytes[last].toInt() and 0xFF
  val length = if (first >= 0xF0) 4 else if (first >= 0xE0) 3 else if (first >= 0xC0) 2 else 1
  return if (last + length > bytes.size) last else bytes.size
}

/** Text as Windows programs write it: in Unicode with or without a mark at the start, or in the old way for Western Europe. */
fun decodeText(bytes: ByteArray, isCut: Boolean = false): String {
  fun starts(vararg mark: Int) = bytes.size >= mark.size && mark.indices.all { bytes[it].toInt() and 0xFF == mark[it] }
  val text = when {
    starts(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    starts(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    starts(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    else -> {
      val end = if (isCut) wholeLetters(bytes) else bytes.size
      try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, end)).toString()
      } catch (_: CharacterCodingException) {
        String(bytes, Charset.forName("windows-1252"))
      }
    }
  }
  return text.replace("\r\n", "\n").replace('\r', '\n').replace("\u0000", "")
}
