package com.tv.shelf.player.smb

import com.hierynomus.security.Mac
import com.hierynomus.security.SecurityProvider
import com.hierynomus.security.bc.BCSecurityProvider
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Checks the signatures of what PCs send with the processor's own AES. Windows signs everything, and the library works that out step by
 * step, which kept a TV from receiving more than about 80 Mbit/s. That is too little for the largest films. The result is the same.
 */
class FastSecurity(private val usual: SecurityProvider = BCSecurityProvider()) : SecurityProvider by usual {
  override fun getMac(name: String): Mac = when {
    name.equals("AesCmac", ignoreCase = true) -> AesCmac()
    name.equals("HmacSHA256", ignoreCase = true) -> SystemMac("HmacSHA256")
    else -> usual.getMac(name)
  }
}

private class SystemMac(private val name: String) : Mac {
  private val mac = javax.crypto.Mac.getInstance(name)
  override fun init(key: ByteArray) = mac.init(SecretKeySpec(key, name))
  override fun update(b: Byte) = mac.update(b)
  override fun update(array: ByteArray) = mac.update(array)
  override fun update(array: ByteArray, offset: Int, length: Int) = mac.update(array, offset, length)
  override fun doFinal(): ByteArray = mac.doFinal()
  override fun reset() = mac.reset()
}

/** AES-CMAC as in RFC 4493. Android has it under no name that all versions know, but it is little more than AES in CBC mode. */
internal class AesCmac : Mac {
  private val cipher = Cipher.getInstance("AES/CBC/NoPadding")
  /** For the last block, whether that is a whole one or not. */
  private lateinit var whole: ByteArray
  private lateinit var partial: ByteArray
  /** The last block is treated in another way, and only the end tells which one that was. */
  private val held = ByteArray(BLOCK)
  private var count = 0
  private val one = ByteArray(1)
  private var out = ByteArray(0)

  override fun init(key: ByteArray) {
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(BLOCK)))
    whole = doubled(cipher.doFinal(ByteArray(BLOCK)))
    partial = doubled(whole)
    count = 0
  }

  override fun update(b: Byte) {
    one[0] = b
    update(one, 0, 1)
  }
  override fun update(array: ByteArray) = update(array, 0, array.size)
  override fun update(array: ByteArray, offset: Int, length: Int) {
    var at = offset
    var left = length
    while (left > 0) {
      if (count == BLOCK) {
        work(held, 0, BLOCK)
        count = 0
      }
      // Whole blocks go straight through, except for what may be the last one.
      val straight = if (count == 0) minOf((left - 1) / BLOCK * BLOCK, PIECE) else 0
      if (straight > 0) {
        work(array, at, straight)
        at += straight
        left -= straight
      } else {
        val some = minOf(BLOCK - count, left)
        array.copyInto(held, count, at, at + some)
        count += some
        at += some
        left -= some
      }
    }
  }

  private fun work(array: ByteArray, offset: Int, length: Int) {
    if (out.size < length) out = ByteArray(length)
    cipher.update(array, offset, length, out)
  }

  override fun doFinal(): ByteArray {
    val isWhole = count == BLOCK
    if (!isWhole) {
      held.fill(0, count)
      held[count] = 0x80.toByte()
    }
    val key = if (isWhole) whole else partial
    for (i in held.indices) held[i] = (held[i].toInt() xor key[i].toInt()).toByte()
    count = 0
    // Also brings the cipher back to its start.
    return cipher.doFinal(held)
  }

  override fun reset() {
    cipher.doFinal()
    count = 0
  }

  private fun doubled(block: ByteArray) = ByteArray(BLOCK) { i ->
    val next = if (i + 1 < BLOCK) (block[i + 1].toInt() and 0xFF) ushr 7 else if (block[0] < 0) 0x87 else 0
    ((block[i].toInt() shl 1) xor next).toByte()
  }

  private companion object {
    const val BLOCK = 16
    const val PIECE = 64 * 1024
  }
}
