package com.tv.shelf.player

import com.tv.shelf.player.photos.Album
import com.tv.shelf.player.photos.PhotoScanner
import com.tv.shelf.player.photos.fitted
import com.tv.shelf.player.smb.RemoteEntry
import com.tv.shelf.player.smb.RemoteFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotosTest {
  /** Folders end with a backslash. The number of a file is its time. */
  private class Pc(vararg val paths: Pair<String, Int>) : RemoteFiles {
    override fun shareNames() = listOf("D")
    override fun list(share: String, path: String) = paths.map { (p, time) -> p.trimEnd('\\') to (time to p.endsWith('\\')) }
      .filter { (p, _) -> p.substringBeforeLast('\\', "") == path }
      .map { (p, about) -> RemoteEntry(p.substringAfterLast('\\'), about.second, if ("icon" in p) 900 else 2_000_000, about.first.toLong(), isHidden = "hidden" in p) }
  }

  private fun scan(share: String, vararg paths: Pair<String, Int>) = mutableListOf<Album>().also { all -> PhotoScanner(Pc(*paths)).scan(share, all::add) }

  @Test fun makesAnAlbumOfEveryFolderWithPhotos() {
    val albums = scan(
      "D", "Pictures\\" to 0, "Pictures\\old.jpg" to 1, "Pictures\\new.HEIC" to 5, "Pictures\\Trip\\" to 0, "Pictures\\Trip\\a.png" to 3, "Pictures\\Trip\\film.mp4" to 9,
      "Downloads\\" to 0, "Downloads\\icon.png" to 1, "Downloads\\Empty\\" to 0, "Downloads\\hidden\\" to 0, "Downloads\\hidden\\x.jpg" to 1,
      "Downloads\\node_modules\\" to 0, "Downloads\\node_modules\\x.jpg" to 1, "Private\\" to 0, "Private\\x.jpg" to 1,
    )
    assertEquals(listOf("Pictures", "Trip"), albums.map { it.name })
    assertEquals(listOf("new.HEIC", "old.jpg"), albums[0].photos.map { it.name })
    assertEquals("D:\\Pictures\\Trip", albums[1].place)
  }

  @Test fun acceptsAFolderThatIsSharedByItself() {
    val album = scan("Photos", "a.jpg" to 1).single()
    assertEquals("Photos", album.name)
    assertEquals("a.jpg", album.photos.single().path)
    assertEquals("Photos", album.place)
  }

  @Test fun tellsPhotosFromOtherFiles() {
    assertTrue(PhotoScanner.isPhoto("IMG_1.JPG", 3_000_000))
    assertFalse(PhotoScanner.isPhoto("button.png", 2_000))
    assertFalse(PhotoScanner.isPhoto("clip.mp4", 3_000_000))
    assertFalse(PhotoScanner.isPhoto("jpg", 3_000_000))
  }

  @Test fun fitsPhotosIntoTheScreen() {
    assertEquals(1440 to 1080, fitted(4000, 3000, 1920, 1080))
    assertEquals(810 to 1080, fitted(3000, 4000, 1920, 1080))
    assertEquals(300 to 200, fitted(300, 200, 1920, 1080))
    assertEquals(1920 to 1, fitted(20_000, 3, 1920, 1080))
  }
}
