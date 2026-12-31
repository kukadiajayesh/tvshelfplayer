package com.tv.shelf.player

import com.tv.shelf.player.data.Drive
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.SavedLibrary
import com.tv.shelf.player.data.Subtitle
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.VideoTitle
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SavedLibraryTest {
  @get:Rule val temporary = TemporaryFolder()

  private val film = Video("H", "Downloads\\Fílm.mkv", VideoTitle("Fílm (2020)", "4K"), 92_800_000_000, 5, listOf(Subtitle("Downloads\\a.srt", "en")), "https://x/y")
  private val plain = Video("H", "Downloads\\Show\\1.mkv", VideoTitle("1", null), 1, 2)
  private val drives = listOf(
    Drive("H", Folder("H", "Downloads", "Downloads", listOf(Folder("H", "Downloads\\Show", "Show", emptyList(), listOf(plain, plain.copy(path = "2")))), listOf(film))),
    Drive("F", Folder("F", "Downloads", "Downloads", emptyList(), emptyList())),
  )

  @Test fun returnsWhatWasSaved() {
    val file = temporary.root.resolve("library")
    SavedLibrary(file).save("pc|me", drives)
    assertEquals(drives, SavedLibrary(file).load("pc|me"))
  }

  @Test fun keepsLibrariesOfDifferentPcsApart() {
    val saved = SavedLibrary(temporary.root.resolve("library"))
    saved.save("pc|me", drives)
    assertEquals(emptyList<Drive>(), saved.load("other|me"))
  }

  @Test fun survivesMissingAndDamagedFiles() {
    val file: File = temporary.root.resolve("library")
    val saved = SavedLibrary(file)
    assertEquals(emptyList<Drive>(), saved.load("pc|me"))
    saved.save("pc|me", drives)
    file.writeBytes(file.readBytes().let { it.copyOf(it.size / 2) })
    assertEquals(emptyList<Drive>(), saved.load("pc|me"))
    saved.save("pc|me", drives)
    saved.clear()
    assertEquals(emptyList<Drive>(), saved.load("pc|me"))
  }
}
