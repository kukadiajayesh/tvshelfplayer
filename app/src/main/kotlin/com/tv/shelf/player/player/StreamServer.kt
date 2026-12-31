package com.tv.shelf.player.player

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** A file for another app. [address] is only for the app itself; the other one gets to see the [name]. */
data class SharedFile(val name: String, val mimeType: String, val address: String)

/** A file that is open from some position to its end. */
interface OpenFile : Closeable {
  /** From the position it was opened at. */
  val length: Long
  /** How much was read, negative at the end. */
  fun read(buffer: ByteArray): Int
}

class PositionOutOfRange : IOException()

/**
 * Hands videos to other players on this device over HTTP, which all of them can read and skip around in.
 * That way none of them needs to know the PC or its password. Nothing outside the device can connect, and other
 * apps on it would have to guess the random part of the address.
 */
class StreamServer(private val open: (file: SharedFile, position: Long) -> OpenFile) : Closeable {
  private var server: ServerSocket? = null
  @Volatile private var offered = emptyMap<String, SharedFile>()
  private val connections = ConcurrentHashMap.newKeySet<Socket>()
  @Volatile private var lastUse = System.nanoTime()

  /** How long nothing has been sent. A player that is paused stays connected all that time, or it may not. */
  val idleMillis get() = (System.nanoTime() - lastUse) / 1_000_000
  val isConnected get() = connections.isNotEmpty()

  /** The addresses of [files], in the same order. They replace the ones from before. */
  @Synchronized
  fun offer(files: List<SharedFile>): List<String> {
    lastUse = System.nanoTime()
    val socket = server ?: ServerSocket(0, 50, LOOPBACK).also {
      server = it
      thread(name = "streams", isDaemon = true) { accept(it) }
    }
    val tokens = files.map { newToken() }
    offered = tokens.zip(files).toMap()
    return tokens.zip(files) { token, file ->
      "http://127.0.0.1:${socket.localPort}/$token/${URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")}"
    }
  }

  @Synchronized
  override fun close() {
    offered = emptyMap()
    server?.close()
    server = null
    connections.forEach { runCatching { it.close() } }
  }

  private fun accept(server: ServerSocket) {
    while (true) {
      val socket = try {
        server.accept()
      } catch (_: IOException) {
        if (server.isClosed) return
        Thread.sleep(100)
        continue
      }
      if (connections.size >= MAX_CONNECTIONS) {
        runCatching { socket.close() }
        continue
      }
      connections += socket
      thread(name = "stream", isDaemon = true) {
        try {
          socket.use { answer(it) }
        } catch (_: IOException) {
          // Players hang up whenever the viewer skips.
        } finally {
          lastUse = System.nanoTime()
          connections -= socket
        }
      }
    }
  }

  private fun answer(socket: Socket) {
    socket.soTimeout = REQUEST_TIMEOUT_MS
    val lines = readHead(socket.getInputStream()) ?: return
    val out = socket.getOutputStream()
    val (method, path) = lines.first().split(' ').takeIf { it.size >= 2 } ?: return out.head("400 Bad Request")
    if (method != "GET" && method != "HEAD") return out.head("405 Method Not Allowed", "Allow: GET, HEAD")
    // The name counts too: MX Player also asks for subtitles of the same name, and must not get the film for them.
    val file = offered[path.split('/').getOrNull(1)]?.takeIf { it.name == nameIn(path) } ?: return out.head("404 Not Found")
    val range = lines.drop(1).firstOrNull { it.startsWith("range:", ignoreCase = true) }?.let { Range.parse(it.substringAfter(':')) }
    val start: Long
    val source = try {
      start = range?.start ?: range?.last?.let { last -> open(file, 0).use { maxOf(0, it.length - last) } } ?: 0
      open(file, start)
    } catch (_: PositionOutOfRange) {
      return out.head("416 Range Not Satisfiable")
    } catch (_: IOException) {
      return out.head("503 Service Unavailable")
    }
    val size = start + source.length
    val end = minOf(range?.end ?: Long.MAX_VALUE, size - 1)
    if (range != null && start >= size) return source.use { out.head("416 Range Not Satisfiable", "Content-Range: bytes */$size") }
    val headers = listOfNotNull(
      "Content-Type: ${file.mimeType}",
      "Accept-Ranges: bytes",
      "Content-Length: ${end + 1 - start}",
      "Content-Range: bytes $start-$end/$size".takeIf { range != null },
    )
    var current = source
    try {
      out.head(if (range != null) "206 Partial Content" else "200 OK", *headers.toTypedArray())
      if (method == "HEAD") return
      val buffer = ByteArray(BUFFER)
      var position = start
      var isSecondTry = false
      while (position <= end) {
        val count = try {
          current.read(buffer)
        } catch (e: IOException) {
          // The PC drops connections that were paused for long. The player should not notice.
          if (isSecondTry) throw e
          isSecondTry = true
          current.close()
          current = open(file, position)
          continue
        }
        if (count < 0) return
        isSecondTry = false
        val wanted = minOf(count.toLong(), end + 1 - position).toInt()
        out.write(buffer, 0, wanted)
        position += wanted
        lastUse = System.nanoTime()
      }
    } finally {
      current.close()
    }
  }

  /** Players may escape other characters than the address did, so only the plain name can be compared. */
  private fun nameIn(path: String) = try {
    URLDecoder.decode(path.substringBefore('?').split('/').getOrElse(2) { "" }.replace("+", "%2B"), "UTF-8")
  } catch (_: IllegalArgumentException) {
    null
  }

  /** The request line and headers, or null when it is not a request. */
  private fun readHead(input: InputStream): List<String>? {
    val head = StringBuilder()
    while (!head.endsWith("\r\n\r\n")) {
      val byte = input.read()
      if (byte < 0 || head.length > MAX_HEAD) return null
      head.append(byte.toChar())
    }
    return head.trim().lines()
  }

  private fun OutputStream.head(status: String, vararg headers: String) {
    val length = if (headers.any { it.startsWith("Content-Length") }) emptyList() else listOf("Content-Length: 0")
    write((listOf("HTTP/1.1 $status") + headers + length + "Connection: close" + "" + "").joinToString("\r\n").toByteArray())
    flush()
  }

  /** Either from [start], up to and including [end] if given, or only the [last] bytes. */
  private class Range(val start: Long?, val end: Long?, val last: Long?) {
    companion object {
      private val syntax = Regex("""\s*bytes=(\d*)-(\d*)\s*""")

      /** Null for what a server may ignore: several ranges at once, or nonsense. */
      fun parse(header: String): Range? {
        val (from, to) = syntax.matchEntire(header)?.destructured ?: return null
        val start = from.toLongOrNull()
        val end = to.toLongOrNull()
        return when {
          start == null && end == null -> null
          start == null -> Range(null, null, last = end)
          end != null && end < start -> null
          else -> Range(start, end, null)
        }
      }
    }
  }

  private companion object {
    val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    const val REQUEST_TIMEOUT_MS = 30_000
    const val MAX_HEAD = 16 * 1024
    /** Far more than any player opens. */
    const val MAX_CONNECTIONS = 32
    const val BUFFER = 256 * 1024
    val random = SecureRandom()

    fun newToken() = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
  }
}
