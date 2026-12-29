package com.harvi.pcvideos.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.harvi.pcvideos.BuildConfig
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Remembers the PC connection. The password is encrypted with a key that never leaves the TV. */
class ConfigStore(context: Context) {
  private val prefs = context.getSharedPreferences("connection", Context.MODE_PRIVATE)

  /** What was saved on the TV, or else the values built in from connection.properties. */
  fun load(): PcConfig {
    if (!prefs.contains("host")) {
      return PcConfig(BuildConfig.PC_HOST, BuildConfig.PC_USERNAME, BuildConfig.PC_PASSWORD, BuildConfig.PC_SHARES)
    }
    return PcConfig(
      host = prefs.getString("host", "").orEmpty(),
      username = prefs.getString("username", "").orEmpty(),
      // An unreadable password (for example after a key reset) just has to be typed again.
      password = prefs.getString("password", null)?.let { runCatching { decrypt(it) }.getOrNull() }.orEmpty(),
      shares = prefs.getString("shares", "").orEmpty(),
    )
  }

  fun save(config: PcConfig) = prefs.edit {
    putString("host", config.host)
    putString("username", config.username)
    putString("password", encrypt(config.password))
    putString("shares", config.shares)
  }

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
    const val KEY_ALIAS = "pc-password"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val IV_BYTES = 12
  }
}
