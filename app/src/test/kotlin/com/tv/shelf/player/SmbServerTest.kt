package com.tv.shelf.player

import com.hierynomus.mserref.NtStatus
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.smb.SmbPool
import com.tv.shelf.player.smb.VideoScanner
import com.tv.shelf.player.smb.apiStatus
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Test

/**
 * Talks to a real SMB server. Skipped unless SMB_TEST_HOST, SMB_TEST_USER and SMB_TEST_PASSWORD are set,
 * so it can also be pointed at the actual PC.
 */
class SmbServerTest {
  private lateinit var config: PcConfig

  @Before fun readEnvironment() {
    assumeNotNull(System.getenv("SMB_TEST_HOST"))
    config = PcConfig(System.getenv("SMB_TEST_HOST")!!, System.getenv("SMB_TEST_USER").orEmpty(), System.getenv("SMB_TEST_PASSWORD").orEmpty())
  }

  @Test fun findsAndReadsVideos() = SmbPool(config).use { pool ->
    val shares = pool.shareNames()
    println("shares: $shares")
    val drives = runBlocking { shares.flatMap { VideoScanner(pool).scan(it) } }
    drives.forEach { d -> d.root.allVideos().forEach { println("${d.label} ${it.title} ${it.path} ${it.subtitles}") } }
    val video = drives.flatMap { it.root.allVideos() }.first()
    pool.open(video.share, video.path).use { file ->
      val buffer = ByteArray(64 * 1024)
      assertTrue(file.read(buffer, 0L, 0, buffer.size) > 0)
      // A read that runs over the end returns just what is left.
      assertEquals(100, file.read(buffer, video.sizeBytes - 100, 0, buffer.size))
    }
  }

  @Test fun reportsWrongPassword() = SmbPool(config.copy(password = "definitely wrong")).use { pool ->
    try {
      pool.shareNames()
      fail("signed in with a wrong password")
    } catch (e: IOException) {
      assertEquals(NtStatus.STATUS_LOGON_FAILURE, e.apiStatus())
    }
  }
}
