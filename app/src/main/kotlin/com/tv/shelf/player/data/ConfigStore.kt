package com.tv.shelf.player.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.tv.shelf.player.BuildConfig
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Remembers the PCs. The passwords are encrypted with a key that never leaves the TV. */
class ConfigStore(context: Context) {
  private val prefs = context.getSharedPreferences("connection", Context.MODE_PRIVATE)

  /** What was saved on the TV, or else the PC built in from connection.properties. */
  fun load(): List<PcConfig> {
    val ids = prefs.getString(IDS, null)
      ?: return listOf(
        // Before there could be several, only the first PC was saved.
        if (prefs.contains("host")) load("") else PcConfig(BuildConfig.PC_HOST, BuildConfig.PC_USERNAME, BuildConfig.PC_PASSWORD, BuildConfig.PC_SHARES)
      ).filter { it.isComplete }
    return ids.split(',').filter { it.isNotEmpty() }.map { load(if (it == FIRST) "" else it) }
  }

  private fun load(id: String): PcConfig {
    fun text(name: String) = prefs.getString(key(id, name), "").orEmpty()
    return PcConfig(
      host = text("host"),
      username = text("username"),
      // An unreadable password (for example after a key reset) just has to be typed again.
      password = prefs.getString(key(id, "password"), null)?.let { runCatching { decrypt(it) }.getOrNull() }.orEmpty(),
      shares = text("shares"),
      name = text("name"),
      id = id,
      folders = text("folders"),
    )
  }

  /**
   * Saves that there are exactly [all]; what is not among them is forgotten, password included.
   * Only [changed] is written anew: a password that could not be read this time must not be replaced by nothing.
   * With [keepsPassword] not even the password of that one, if it has been saved before.
   */
  fun save(all: List<PcConfig>, changed: PcConfig? = null, keepsPassword: Boolean = false) = prefs.edit {
    val before = prefs.getString(IDS, FIRST).orEmpty().split(',').filter { it.isNotEmpty() }.map { if (it == FIRST) "" else it }
    (before - all.map { it.id }.toSet()).forEach { id -> FIELDS.forEach { remove(key(id, it)) } }
    all.filter { it.id == changed?.id || !prefs.contains(key(it.id, "host")) }.forEach { pc ->
      putString(key(pc.id, "host"), pc.host)
      putString(key(pc.id, "username"), pc.username)
      // None at all needs no key, which some devices cannot make.
      if (!keepsPassword || !prefs.contains(key(pc.id, "host"))) putString(key(pc.id, "password"), if (pc.password.isEmpty()) "" else encrypt(pc.password))
      putString(key(pc.id, "shares"), pc.shares)
      putString(key(pc.id, "name"), pc.name)
      putString(key(pc.id, "folders"), pc.folders)
    }
    putString(IDS, all.joinToString(",") { it.id.ifEmpty { FIRST } })
  }

  /** An id no added PC had before: what is remembered about the videos of a removed one must not turn up on another. */
  fun newId(): String {
    val number = prefs.getInt(LAST_NUMBER, 1) + 1
    prefs.edit { putInt(LAST_NUMBER, number) }
    return "pc$number"
  }

  private fun key(id: String, name: String) = if (id.isEmpty()) name else "$id.$name"

  private fun key(): SecretKey {
    val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
      init(
        KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .build()
      )
      generateKey()
    }
  }

  private fun encrypt(text: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
    return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
  }

  private fun decrypt(encoded: String): String {
    val bytes = Base64.decode(encoded, Base64.NO_WRAP)
    val cipher = Cipher.getInstance(TRANSFORMATION).apply {
      init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
    }
    return String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
  }

  private companion object {
    const val IDS = "ids"
    const val FIRST = "first"
    const val LAST_NUMBER = "last-number"
    val FIELDS = listOf("host", "username", "password", "shares", "name", "folders")
    const val KEY_ALIAS = "pc-password"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val IV_BYTES = 12
  }
}
