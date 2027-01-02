package com.tv.shelf.player.account

import com.tv.shelf.player.data.PcConfig
import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts the passwords of the PCs for the account, with a key that comes from the id of the viewer's Google account. So every
 * device of the viewer can read them without asking for anything. That id is not in the database, whose entries only have
 * the one Firebase gives the viewer, [userId]. But it is no secret either: whoever knows it and has the entries can read them.
 */
class PasswordLock(private val googleId: String, private val userId: String) {
  private val secret by lazy {
    SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(googleId.toCharArray(), "TvShelfPlayer|$userId".toByteArray(), ROUNDS, 256)).encoded
  }
  private val key by lazy { SecretKeySpec(hash(secret, "password"), "AES") }
  private val starts by lazy { hash(secret, "start") }

  /** Always the same for the same password, or the devices would send it to each other for ever. Only fits this PC and its user. */
  fun close(pc: PcConfig): String {
    // Another password needs another start. This one also differs from PC to PC.
    val start = hash(starts, "${ownerOf(pc)}|${pc.password}").copyOf(START_BYTES)
    return Base64.getEncoder().encodeToString(start + cipher(Cipher.ENCRYPT_MODE, pc, start).doFinal(pc.password.toByteArray()))
  }

  /** The password in [text] for [pc], or null if it is not for this PC or not from this account. */
  fun open(pc: PcConfig, text: String): String? = try {
    val bytes = Base64.getDecoder().decode(text)
    if (bytes.size <= START_BYTES) null
    else String(cipher(Cipher.DECRYPT_MODE, pc, bytes.copyOf(START_BYTES)).doFinal(bytes, START_BYTES, bytes.size - START_BYTES)).ifEmpty { null }
  } catch (_: GeneralSecurityException) {
    null
  } catch (_: IllegalArgumentException) {
    null
  }

  private fun cipher(mode: Int, pc: PcConfig, start: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
    init(mode, key, GCMParameterSpec(128, start))
    updateAAD(ownerOf(pc).toByteArray())
  }

  private fun ownerOf(pc: PcConfig) = "${pc.host}|${pc.username}".lowercase()
  private fun hash(key: ByteArray, text: String): ByteArray = Mac.getInstance("HmacSHA256").run {
    init(SecretKeySpec(key, "HmacSHA256"))
    doFinal(text.toByteArray())
  }

  private companion object {
    /** The id is long enough not to be guessed. More would only keep a TV busy. */
    const val ROUNDS = 10_000
    const val START_BYTES = 12
  }
}

/**
 * What the account should have as the password of [pc]: the one of this device, or what is [there] already.
 * Null if the account has nothing, or something that this device still has to take over.
 * One that [isHeldBack] was typed for another viewer, whose password is nobody else's business.
 */
internal fun sharedPassword(pc: PcConfig, there: Fields?, lock: PasswordLock?, isHeldBack: Boolean): String? {
  val text = there?.takeIf { pcOf(it)?.isSameAccount(pc) == true }?.get(PASSWORD) as? String
  return when {
    lock == null -> text
    pc.password.isNotEmpty() -> if (isHeldBack) text else lock.close(pc)
    else -> text?.takeIf { lock.open(pc, it) == null }
  }
}

/** Recognises the password of [pc] again without giving it away. */
internal fun markOf(pc: PcConfig, salt: String): String {
  val bytes = "$salt|${pc.host}|${pc.username}".lowercase().toByteArray()
  val hash = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pc.password.toCharArray(), bytes, 10_000, 256)).encoded
  return "${pc.id}|${Base64.getEncoder().encodeToString(hash)}"
}

internal const val PASSWORD = "password"
internal const val FOLDERS = "folders"
