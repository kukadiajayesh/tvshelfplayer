package com.tv.shelf.player

import com.hierynomus.security.Mac
import com.hierynomus.security.bc.BCSecurityProvider
import com.tv.shelf.player.smb.FastSecurity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class FastSecurityTest {
  private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
  private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

  @Test fun signsAsTheStandardSays() {
    // RFC 4493, section 4.
    val text = bytes("6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e5130c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710")
    val mac = FastSecurity().getMac("AesCmac").apply { init(bytes("2b7e151628aed2a6abf7158809cf4f3c")) }
    for ((length, expected) in listOf(
      0 to "bb1d6929e95937287fa37d129b756746", 16 to "070a16b46b4d4144f79bdd9dd04a287c", 40 to "dfa66747de9ae63030ca32611497c827", 64 to "51f0bebf7e3b9d92fc49741779363cfe",
    )) {
      mac.update(text, 0, length)
      assertEquals(expected, mac.doFinal().hex())
    }
  }

  @Test fun signsAsTheLibraryDoes() {
    val random = Random(1)
    for (name in listOf("AesCmac", "HmacSHA256")) repeat(300) { round ->
      val key = random.nextBytes(16)
      // Up to more than goes through at once, and in pieces of any size, as a packet is put together.
      val data = random.nextBytes(if (round % 10 == 0) random.nextInt(200_000) else random.nextInt(100))
      fun sign(mac: Mac): ByteArray {
        mac.init(key)
        mac.update(random.nextBytes(20))
        mac.reset()
        var at = 0
        while (at < data.size) {
          val some = minOf(random.nextInt(1, if (round % 20 < 10) 50 else 150_000), data.size - at)
          if (some == 1) mac.update(data[at]) else mac.update(data, at, some)
          at += some
        }
        return mac.doFinal()
      }
      assertArrayEquals("$name $round", sign(BCSecurityProvider().getMac(name)), sign(FastSecurity().getMac(name)))
    }
  }

  @Test fun signsAWholeReadAtOnce() {
    // As it lies in the buffer of a packet: 1 MB behind a header.
    val (key, data) = Random(2).run { nextBytes(16) to nextBytes(1024 * 1024 + 80) }
    fun sign(mac: Mac) = mac.run { init(key); update(data, 3, 48); update(ByteArray(16)); update(data, 67, data.size - 67); doFinal() }
    assertArrayEquals(sign(BCSecurityProvider().getMac("AesCmac")), sign(FastSecurity().getMac("AesCmac")))
  }
}
