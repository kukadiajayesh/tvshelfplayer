package com.tv.shelf.player.gdrive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The viewer has to pick a Google account or agree first; [prompt] opens Google's own screen for it. */
class SignInNeeded(val prompt: PendingIntent) : IOException("Not signed in to Google")
class HttpError(val status: Int, val body: String) : IOException("HTTP $status")

/**
 * Asks Google for things in the name of the viewer, with an account that is already on the device and only for [permission],
 * which can be several with spaces in between.
 * Google Play services keeps the sign-in; the app itself stores no token. [service] is what to call it when something goes wrong.
 */
class GoogleAccess(context: Context, private val permission: String, private val service: String) {
  private val client = Identity.getAuthorizationClient(context)

  /** Call with what Google's sign-in screen returned. Null when it worked, or else what went wrong. */
  fun signInProblem(data: Intent?): String? = if (data == null) CANCELLED else try {
    client.getAuthorizationResultFromIntent(data)
    null
  } catch (e: ApiException) {
    if (e.statusCode == CommonStatusCodes.CANCELED) CANCELLED else explain(IOException(e))
  }

  /** The access token in what the sign-in screen returned, for the account that was chosen there. */
  fun chosenToken(data: Intent): String? = client.getAuthorizationResultFromIntent(data).accessToken

  /** A valid access token. Blocks. With [choosesAccount] Google asks for the account even if it knows one already. */
  fun token(choosesAccount: Boolean = false): String {
    val request = AuthorizationRequest.builder().setRequestedScopes(permission.split(' ').map(::Scope))
    if (choosesAccount) request.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
    val result = await(client.authorize(request.build()))
    if (result.hasResolution()) throw SignInNeeded(result.pendingIntent ?: throw IOException("Google returned no sign-in screen"))
    return result.accessToken ?: throw IOException("Google returned no access token")
  }

  /** Makes the next [token] a new one, after Google turned [token] down. Blocks. */
  fun forget(token: String) {
    await(client.clearToken(ClearTokenRequest.builder().setToken(token).build()))
  }

  /** Runs [request] with a token, and once more with a new token if Google says the first has expired. Blocks. */
  fun <T> withToken(isExpired: (IOException) -> Boolean, request: (String) -> T): T {
    val token = token()
    return try {
      request(token)
    } catch (e: IOException) {
      if (!isExpired(e)) throw e
      forget(token)
      request(token())
    }
  }

  /** Only for addresses of Google: the token goes along. [json] is sent if there is any. Blocks. */
  fun fetch(url: String, method: String = "GET", json: String? = null): ByteArray = withToken({ it is HttpError && it.status == 401 }) { token ->
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
      connection.requestMethod = method
      connection.connectTimeout = TIMEOUT_MS
      connection.readTimeout = TIMEOUT_MS
      connection.setRequestProperty("Authorization", "Bearer $token")
      if (json != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(json.encodeToByteArray()) }
      }
      if (connection.responseCode != 200) {
        throw HttpError(connection.responseCode, connection.errorStream?.use { it.readBytes().decodeToString() }.orEmpty())
      }
      connection.inputStream.use { it.readBytes() }
    } finally {
      connection.disconnect()
    }
  }

  private fun <T> await(task: Task<T>): T = try {
    Tasks.await(task, 30, TimeUnit.SECONDS)
  } catch (e: ExecutionException) {
    throw IOException(e.cause ?: e)
  } catch (e: TimeoutException) {
    throw IOException(e)
  } catch (e: InterruptedException) {
    // Players and screens stop a load this way; it is not a failure.
    Thread.currentThread().interrupt()
    throw InterruptedIOException().also { it.initCause(e) }
  }

  fun explain(e: IOException): String {
    val api = e.cause as? ApiException
    return when {
      e is HttpError && ("accessNotConfigured" in e.body || "SERVICE_DISABLED" in e.body) ->
        "The $service API is not turned on in this app's Google Cloud project."
      e is HttpError -> "$service answered with an error (${e.status})."
      api?.statusCode == CommonStatusCodes.DEVELOPER_ERROR ->
        "Google does not recognise this app yet. Register its package name and signing key in Google Cloud."
      api?.statusCode == CommonStatusCodes.NETWORK_ERROR -> "Can't reach Google. Check the internet connection."
      api != null -> "Google sign-in failed on this device (code ${api.statusCode})."
      else -> "Can't reach $service. Check the internet connection."
    }
  }

  private companion object {
    const val CANCELLED = "Sign-in was cancelled, or Google does not recognise this app yet."
    const val TIMEOUT_MS = 20_000
  }
}
