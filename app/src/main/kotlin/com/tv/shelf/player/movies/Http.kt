package com.tv.shelf.player.movies

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** [status] tells a refused key (401, 403) from a busy service (429, 5xx). Never holds the key. */
class HttpError(val service: String, val status: Int) : IOException("$service answered with $status") {
  /** Google says 400 for a key it does not know. */
  val isKeyRefused get() = status == 401 || status == 403 || status == 400 && service == "Gemini"
}

internal object Http {
  private const val TIMEOUT_MS = 30_000

  /** Sends [body] if there is one. Blocks. */
  fun request(service: String, url: String, headers: Map<String, String> = emptyMap(), body: String? = null): ByteArray {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = TIMEOUT_MS
      connection.readTimeout = TIMEOUT_MS
      headers.forEach(connection::setRequestProperty)
      if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toByteArray()) }
      }
      if (connection.responseCode != 200) throw HttpError(service, connection.responseCode)
      return connection.inputStream.use { it.readBytes() }
    } finally {
      connection.disconnect()
    }
  }
}
