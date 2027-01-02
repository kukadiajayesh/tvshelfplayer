package com.tv.shelf.player

import com.tv.shelf.player.photos.Album
import com.tv.shelf.player.photos.Drift
import com.tv.shelf.player.photos.LINKED_SHARE
import com.tv.shelf.player.photos.PICKED_SHARE
import com.tv.shelf.player.photos.Photo
import com.tv.shelf.player.photos.PhotoScanner
import com.tv.shelf.player.photos.SavedAlbums
import com.tv.shelf.player.photos.decodeAlbums
import com.tv.shelf.player.photos.decodeDevice
import com.tv.shelf.player.photos.decodeItems
import com.tv.shelf.player.photos.encodeAlbums
import com.tv.shelf.player.photos.fitted
import com.tv.shelf.player.smb.RemoteEntry
import com.tv.shelf.player.smb.RemoteFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class PhotosTest {
  @get:Rule val temporary = TemporaryFolder()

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

  @Test fun remembersTheAlbumsOfThePcs() {
    val file = temporary.root.resolve("albums")
    val trip = Album("D", "Pictures\\Goa", "Goa", listOf(Photo("D", "Pictures\\Goa\\é 1.jpg", 5_000_000_000, 9), Photo("D", "Pictures\\Goa\\2.jpg", 2, 3)))
    val shared = Album("pc2:Photos", "", "Photos", listOf(Photo("pc2:Photos", "a.jpg", 1, 1)))
    val picked = Album(PICKED_SHARE, "", "Google Photos", listOf(Photo(PICKED_SHARE, "/data/a.jpg", 1, 1, "a")))
    val owners = mapOf("" to "192.168.1.20|me|", "pc2" to "pc2|192.168.1.30|me|")
    SavedAlbums(file).save(listOf(trip, shared, picked), owners)
    // Google Photos keeps its own.
    assertEquals(listOf(trip, shared), SavedAlbums(file).load(owners))
    // One PC has another address now, and the other one is gone.
    assertEquals(listOf(shared), SavedAlbums(file).load(owners + ("" to "192.168.1.99|me|")))
    assertEquals(listOf(trip), SavedAlbums(file).load(owners - "pc2"))
    file.writeBytes(file.readBytes().let { it.copyOf(it.size / 2) })
    assertTrue(SavedAlbums(file).load(owners).isEmpty())
    assertTrue(SavedAlbums(temporary.root.resolve("none")).load(owners).isEmpty())
  }

  @Test fun readsTheAlbumsOfGooglePhotos() {
    val fresh = decodeDevice(JSONObject("""{"id":"d1","settingsUri":"https://photos.google.com/x","pollingConfig":{"pollInterval":"7.5s"}}"""))
    assertFalse(fresh.isSet)
    assertTrue(fresh.sources.isEmpty())
    assertEquals(7_500, fresh.pollMs)
    val device = decodeDevice(JSONObject("""{"id":"d1","settingsUri":"u","mediaSourcesSet":true,"mediaSources":[{"id":"s1","displayName":"Goa"},{"id":"highlights"}]}"""))
    assertEquals(listOf("Goa", "Google Photos"), device.sources.map { it.name })

    val items = decodeItems("s1", JSONObject(
      """{"mediaItems":[
        {"id":"a","createTime":"2024-10-02T15:01:23Z","mediaFile":{"baseUrl":"https://lh3.googleusercontent.com/a","mimeType":"image/jpeg","mediaFileMetadata":{"width":4000,"height":3000}}},
        {"id":"film","mediaFile":{"baseUrl":"https://lh3.googleusercontent.com/f","mimeType":"video/mp4"}},
        {"id":"b","mediaFile":{"baseUrl":"https://lh3.googleusercontent.com/b"}},
        {"id":"gone"}]}"""))
    assertEquals(listOf("https://lh3.googleusercontent.com/a", "https://lh3.googleusercontent.com/b"), items.map { it.second })
    assertEquals(4f / 3, items[0].first.shape!!, 0.001f)
    assertNull(items[1].first.shape)
    assertTrue(decodeItems("s1", JSONObject("{}")).isEmpty())

    // As kept on the device. The addresses are not: they only work for an hour.
    val albums = listOf(Album(LINKED_SHARE, "s1", "Goa", items.map { it.first }))
    assertEquals(albums, decodeAlbums(encodeAlbums(albums)))
    assertFalse("googleusercontent" in encodeAlbums(albums))
  }

  @Test fun movesPhotosWithoutLeavingGaps() {
    // As they fit into the room: two usual photos, one taken upright, a panorama, and one of exactly the same shape.
    val shapes = listOf(1440f to 1080f, 1620f to 1080f, 810f to 1080f, 1920f to 400f, 1920f to 1080f)
    for (seed in 0 until 200) for ((width, height) in shapes) {
      val drift = Drift(Random(seed))
      val places = (0..20).map { drift.at(it / 20f, width, height, 1920f, 1080f) }
      for (place in places) {
        // On each side there is either photo up to the edge, or the photo is in the middle of it.
        fun isFine(size: Float, room: Float, moved: Float) = if (size * place.scale >= room) abs(moved) <= (size * place.scale - room) / 2 + 0.01f else moved == 0f
        assertTrue("$seed $width $place", isFine(width, 1920f, place.x) && isFine(height, 1080f, place.y))
      }
      // It does move, but slowly.
      assertNotEquals(places.first(), places.last())
      assertTrue(hypot(places.last().x - places.first().x, places.last().y - places.first().y) <= 0.11f * 1080)
    }
    assertNotEquals(Drift(Random(1)).at(0f, 1440f, 1080f, 1920f, 1080f), Drift(Random(2)).at(0f, 1440f, 1080f, 1920f, 1080f))
  }

  @Test fun fitsPhotosIntoTheScreen() {
    assertEquals(1440 to 1080, fitted(4000, 3000, 1920, 1080))
    assertEquals(810 to 1080, fitted(3000, 4000, 1920, 1080))
    assertEquals(300 to 200, fitted(300, 200, 1920, 1080))
    assertEquals(1920 to 1, fitted(20_000, 3, 1920, 1080))
  }
}
