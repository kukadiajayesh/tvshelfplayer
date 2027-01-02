package com.tv.shelf.player.smb

import android.os.Process
import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.NaturalOrder
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.Subtitle
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import com.tv.shelf.player.data.driveLetter
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * Finds the videos on a shared drive, or in one folder of it. Hidden folders and those of Windows itself are never read.
 * Before each folder it calls [rest], which can make it wait.
 */
class VideoScanner(private val files: RemoteFiles, private val io: CoroutineDispatcher = quiet, private val rest: suspend () -> Unit = {}) {

  /**
   * Looks through the folder [path], or all of the drive. Each folder that people keep videos in, such as Downloads, is one of
   * the results, and what is anywhere else on the drive comes last. There is always at least one, even without any video.
   * A whole drive can take minutes, so [onFound] gets each result with videos as soon as it is there.
   */
  suspend fun scan(share: String, path: String = "", onFound: (Drive) -> Unit = {}): List<Drive> = withContext(io) {
    val found = look(share, path) { if (it.root.videoCount > 0) onFound(it) }
    found.filter { it.root.videoCount > 0 }.ifEmpty { found.takeLast(1) }
  }

  private suspend fun look(share: String, path: String, onFound: (Drive) -> Unit): List<Drive> = coroutineScope {
    val name = path.substringAfterLast('\\').ifEmpty { PcShare.name(share) }
    val entries = list(share, path)
    if (!isCollection(share, path)) return@coroutineScope listOf(Drive(share, folder(share, path, name, entries, depth = 0)).also(onFound))
    val (places, others) = entries.filter { !isSystem(share, path, it) }
      .partition { it.isDirectory && !it.isHiddenFolder() && (it.name.lowercase() in PLACES || isCollection(share, child(path, it.name))) }
    val found = places.map { async { unlessLocked { look(share, child(path, it.name), onFound) } } }.awaitAll().filterNotNull().flatten()
    // Afterwards, because this is most of the work and hardly ever has anything new.
    found + Drive(share, folder(share, path, name, others, depth = 0, isAnywhere = true)).also(onFound)
  }

  private suspend fun list(share: String, path: String): List<RemoteEntry> = try {
    rest()
    runInterruptible(io) { files.list(share, path) }
  } catch (e: InterruptedIOException) {
    currentCoroutineContext().ensureActive()
    throw e
  }

  /** One locked folder must not hide the rest. A lost connection has no status and still fails. */
  private suspend fun <T> unlessLocked(look: suspend () -> T): T? = try {
    look()
  } catch (e: IOException) {
    if (e.apiStatus() == null) throw e
    null
  }

  /** If it [isAnywhere], it may as well belong to a program, a game or a project, which have thousands of folders and no films. */
  private suspend fun folder(share: String, path: String, name: String, all: List<RemoteEntry>, depth: Int, isAnywhere: Boolean = false): Folder = coroutineScope {
    val entries = if (isAnywhere && depth > 0 && isProgram(all)) emptyList() else all
    fun child(entry: RemoteEntry) = child(path, entry.name)
    val videoFiles = entries.filter { !it.isDirectory && it.name.extension() in VIDEO_EXTENSIONS && !isSample(it.name) && !isCode(it.name, it.sizeBytes) }
    val subtitleFiles = entries.filter { !it.isDirectory && it.name.extension() in SUBTITLE_EXTENSIONS }
    val videos = videoFiles.map { file ->
      Video(
        share = share,
        path = child(file),
        title = VideoTitle.parse(file.name),
        sizeBytes = file.sizeBytes,
        modifiedMillis = file.modifiedMillis,
        subtitles = subtitleFiles
          .filter { ownsSubtitle(file.name, it.name, isOnlyVideo = videoFiles.size == 1) }
          .map { Subtitle(child(it), subtitleLabel(it.name, file.name)) },
      )
    }

    val scanned = if (depth >= MAX_DEPTH) emptyList() else entries
      .filter { it.isDirectory && !it.isHiddenFolder() && !isSkipped(it.name) }
      .map { async { unlessLocked { folder(share, child(it), it.name, list(share, child(it)), depth + 1, isAnywhere) } } }
      .awaitAll().filterNotNull().filter { it.videoCount > 0 }

    // A folder holding a single video is just wrapping for it, so show the video itself.
    val (wrappers, folders) = scanned.partition { it.videoCount == 1 }
    Folder(
      share = share,
      path = path,
      // The parser expects a file name, so give it an extension to drop.
      name = if (depth == 0) name else VideoTitle.parse("$name.").name,
      folders = folders.sortedWith(compareBy(NaturalOrder) { it.name }),
      videos = (videos + wrappers.flatMap { it.allVideos() }).sortedWith(compareBy(NaturalOrder) { it.title.name }),
    )
  }

  companion object {
    /** Gives way to everything the viewer can see: all of it at once would keep half of a TV's processor busy. */
    private val quiet by lazy {
      Executors.newFixedThreadPool(AT_ONCE) { work ->
        Thread({
          Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
          work.run()
        }, "video-scanner").apply { isDaemon = true }
      }.asCoroutineDispatcher()
    }
    private const val MAX_DEPTH = 6
    /** More would not be faster, and the videos of a TV that is playing one need some of it. */
    private const val AT_ONCE = 4
    private val DOWNLOADS_NAMES = setOf("downloads", "download")
    /** Folders that are no show or course themselves, so what is in them is shown one by one. */
    private val PLACES = DOWNLOADS_NAMES + setOf(
      "movies", "movie", "films", "film", "videos", "video", "my videos", "series", "web series", "tv", "tv shows", "tv series", "shows", "anime", "torrents", "desktop", "documents",
    )
    private val SYSTEM = setOf("windows", "windows.old", "program files", "program files (x86)", "programdata", "perflogs", "recovery", "msocache", "intel", "amd", "nvidia")
    val VIDEO_EXTENSIONS = setOf(
      "mp4", "m4v", "mkv", "webm", "avi", "mov", "ts", "m2ts", "mts", "mpg", "mpeg", "vob", "flv", "wmv", "3gp", "ogv",
    )
    val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt")
    private val sample = Regex("""(?:^|[.\-_ ])sample$""", RegexOption.IGNORE_CASE)

    fun isDownloads(name: String) = name.lowercase() in DOWNLOADS_NAMES

    private fun child(path: String, name: String) = if (path.isEmpty()) name else "$path\\$name"

    /** Holds the folders of all kinds of things: a whole drive, the folder of all Windows accounts, and that of each. */
    private fun isCollection(share: String, path: String): Boolean {
      val parts = path.split('\\').filter { it.isNotEmpty() }
      val name = PcShare.name(share)
      // Only one folder of a drive may be shared, or the drive under any name.
      val onDrive = if (name.lowercase() in PLACES) return false else if (name.equals(USERS, ignoreCase = true)) listOf(USERS) + parts else parts
      return onDrive.isEmpty() || onDrive.size <= 2 && onDrive[0].equals(USERS, ignoreCase = true)
    }
    private const val USERS = "Users"

    private fun isSystem(share: String, path: String, entry: RemoteEntry) =
      path.isEmpty() && entry.isDirectory && (entry.name.startsWith('$') || entry.name.lowercase() in SYSTEM)

    /** Whether its name says nothing about what is in it, such as a show. */
    fun isPlace(share: String, path: String) = isCollection(share, path) || path.substringAfterLast('\\').ifEmpty { PcShare.name(share) }.lowercase() in PLACES

    /**
     * Without the shares in [drives] that are only a folder of another one, such as `Movies` for `D:\Movies`.
     * The PC does not say so, but then all of their videos are there twice.
     */
    fun withoutRepeats(drives: List<Drive>): List<Drive> {
      val named = drives.filter { driveLetter(it.share) == null && it.root.videoCount > 0 }
      if (named.isEmpty()) return drives
      val onDrives = drives.filter { driveLetter(it.share) != null }.flatMap { it.root.allVideos() }.groupBy { Triple(PcShare.pcId(it.share), it.sizeBytes, it.modifiedMillis) }
      val repeats = named.filter { drive ->
        drive.root.allVideos().all { video -> onDrives[Triple(PcShare.pcId(video.share), video.sizeBytes, video.modifiedMillis)].orEmpty().any { it.path.endsWith("\\${video.path}", ignoreCase = true) } }
      }.toSet()
      return drives.filter { it !in repeats }
    }

    /** Right on a drive or in the folder of an account, where a folder may hold anything, and much more than a few videos. */
    fun isBroad(share: String, path: String) = isCollection(share, path) || isCollection(share, path.substringBeforeLast('\\', ""))

    /** Folders of previews, and of code libraries: those hold thousands of folders and no films. */
    fun isSkipped(folderName: String) = folderName.lowercase() in setOf("sample", "node_modules")

    private val PROJECT = setOf(
      ".git", ".svn", "package.json", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts", "gradlew", "pom.xml", "cmakelists.txt", "makefile", "cargo.toml", "go.mod",
      "pubspec.yaml", "composer.json", "setup.py", "pyproject.toml", "requirements.txt", "__init__.py", "pyvenv.cfg", "androidmanifest.xml",
    )
    private fun isProgram(entries: List<RemoteEntry>): Boolean {
      val types = entries.filter { !it.isDirectory }.map { it.name.extension() }.toSet()
      return "dll" in types || "sln" in types || "exe" in types && types.none { it in VIDEO_EXTENSIONS } || entries.any { it.name.lowercase() in PROJECT }
    }

    fun isSample(name: String) = sample.containsMatchIn(name.substringBeforeLast('.'))

    /** TypeScript code has the same extensions as MPEG recordings, but real recordings are far bigger. */
    fun isCode(name: String, sizeBytes: Long) = name.extension() in setOf("ts", "mts") && sizeBytes < 1_000_000

    /** Alone in its folder, a video owns every subtitle there, whatever the names are. */
    fun ownsSubtitle(videoName: String, subtitleName: String, isOnlyVideo: Boolean): Boolean {
      val base = videoName.substringBeforeLast('.')
      val subtitle = subtitleName.substringBeforeLast('.')
      return isOnlyVideo || subtitle.equals(base, true) || subtitle.startsWith("$base.", true)
    }

    fun subtitleLabel(subtitleName: String, videoName: String): String {
      val base = subtitleName.substringBeforeLast('.')
      val videoBase = videoName.substringBeforeLast('.')
      return base.takeIf { it.startsWith(videoBase, true) }?.drop(videoBase.length)?.trim('.', ' ', '_', '-')
        ?.ifEmpty { "External" } ?: base
    }
  }
}

/** Hidden in Windows, or by the leading dot that other systems and many tools use. */
private fun RemoteEntry.isHiddenFolder() = isHidden || name.startsWith('.')

private fun String.extension() = substringAfterLast('.', "").lowercase()
