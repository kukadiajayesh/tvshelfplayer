package com.tv.shelf.player.account

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.tv.shelf.player.BuildConfig
import com.tv.shelf.player.gdrive.GoogleAccess
import com.tv.shelf.player.gdrive.GoogleDrive
import com.tv.shelf.player.gdrive.SignInNeeded
import com.tv.shelf.player.movies.Http
import com.tv.shelf.player.photos.GoogleAlbums
import com.tv.shelf.player.photos.GooglePhotos
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed interface AccountState {
  data class SignedOut(val isBusy: Boolean = false, val problem: String? = null) : AccountState
  data class SignedIn(val email: String, val name: String) : AccountState {
    val label get() = name.ifBlank { email }
  }
}

/**
 * The Google account that the viewer's settings and lists belong to. They are in a Firebase project that is built in from
 * google-services.json. Without that file nobody is asked to sign in, and everything stays on the device.
 *
 * The same sign-in also opens Google Drive and Google Photos, unless the viewer leaves them out.
 * It goes the same way as for Google Drive alone: Credential Manager, which Firebase suggests, needs Android 14 on a TV.
 */
class Account(private val context: Context, private val scope: CoroutineScope, private val onSignIn: () -> Unit, tables: (memory: SharedPreferences) -> List<Table>) {
  val isAvailable = BuildConfig.FIREBASE_APP.isNotEmpty() && BuildConfig.FIREBASE_KEY.isNotEmpty() && BuildConfig.FIREBASE_PROJECT.isNotEmpty()
  private val saved = context.getSharedPreferences("account", Context.MODE_PRIVATE)
  private val google by lazy { GoogleAccess(context, ACCOUNT, "Google") }
  private val everything by lazy { GoogleAccess(context, "$ACCOUNT ${GoogleDrive.READ_ONLY} ${GooglePhotos.PERMISSION} ${GoogleAlbums.PERMISSION}", "Google") }
  private val tables by lazy { tables(saved) }
  private val sync by lazy { Sync(this.tables, saved) }
  val syncStatus: StateFlow<SyncStatus> get() = sync.status

  private val firebase by lazy {
    FirebaseApp.initializeApp(
      context,
      FirebaseOptions.Builder().setApplicationId(BuildConfig.FIREBASE_APP).setApiKey(BuildConfig.FIREBASE_KEY).setProjectId(BuildConfig.FIREBASE_PROJECT).build(),
    )
  }
  private val auth by lazy { FirebaseAuth.getInstance(firebase) }
  private val database by lazy {
    FirebaseFirestore.getInstance(firebase).apply {
      // The app keeps everything itself. A second copy on the device would only have to be cleared after signing out.
      firestoreSettings = FirebaseFirestoreSettings.Builder().setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
    }
  }

  private val mutableState = MutableStateFlow<AccountState>(AccountState.SignedOut())
  val state: StateFlow<AccountState> = mutableState

  private val mutablePicture = MutableStateFlow<Bitmap?>(null)
  /** The picture of the account, as soon as it is there. */
  val picture: StateFlow<Bitmap?> = mutablePicture
  private val pictureFile = context.filesDir.resolve("viewer-picture")

  /** Whether to ask for the account when the app starts. Once the viewer has answered, it can still be found in Settings. */
  val shouldAsk get() = isAvailable && !saved.getBoolean(ANSWERED, false)
  fun answered() = saved.edit { putBoolean(ANSWERED, true) }

  /** Whether the viewer wants to sign out, and has not lost the account in another way. */
  @Volatile private var isLeaving = false

  /** Call once, when the app starts. */
  fun start() {
    if (!isAvailable) return
    scope.launch(Dispatchers.IO) {
      var wasSignedIn = false
      users().distinctUntilChangedBy { it?.uid }.collectLatest { user ->
        if (user == null) {
          // Asks again the next time, for example after the password of the account was changed.
          if (wasSignedIn && !isLeaving) saved.edit { putBoolean(ANSWERED, false) }
          wasSignedIn = false
          isLeaving = false
          mutableState.value = AccountState.SignedOut()
          mutablePicture.value = null
          pictureFile.delete()
          return@collectLatest
        }
        wasSignedIn = true
        answered()
        mutableState.value = AccountState.SignedIn(user.email.orEmpty(), user.displayName.orEmpty())
        val before = saved.getString(VIEWER, null)
        if (before != user.uid) {
          if (before != null) tables.forEach { it.leave() }
          saved.edit { putString(VIEWER, user.uid) }
        }
        val googleId = user.providerData.firstOrNull { it.providerId == GoogleAuthProvider.PROVIDER_ID }?.uid
        val lock = googleId?.let { PasswordLock(it, user.uid) }
        tables.forEach { it.enter(lock) }
        coroutineScope {
          launch { showPicture(user.photoUrl) }
          sync.run(database.collection("users").document(user.uid))
        }
      }
    }
  }

  /** First the one from the last time, which is there without the internet too. */
  private suspend fun showPicture(address: Uri?) {
    fun show() { BitmapFactory.decodeFile(pictureFile.path)?.let { mutablePicture.value = it } }
    show()
    // Google ends these links with the size it suggests, such as "=s96-c".
    val url = address?.toString()?.replace(Regex("=s\\d+(-c)?$"), "=s$PICTURE-c") ?: return
    if (address.scheme != "https" || address.host?.endsWith(".googleusercontent.com") != true) return
    while (true) {
      try {
        val bytes = runInterruptible { Http.request("Google", url) }
        pictureFile.writeBytes(bytes)
        return show()
      } catch (e: IOException) {
        currentCoroutineContext().ensureActive()
        delay(60_000)
      }
    }
  }

  private fun users(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser) }
    auth.addAuthStateListener(listener)
    awaitClose { auth.removeAuthStateListener(listener) }
  }

  /**
   * Returns Google's own screen if the viewer has to choose an account there first. Then call [finishSignIn].
   * Without [withFiles] it is only for the account, and not for Google Drive and Google Photos as well.
   */
  suspend fun signIn(withFiles: Boolean): PendingIntent? = unlessLeft {
    mutableState.value = AccountState.SignedOut(isBusy = true)
    try {
      enter(runInterruptible(Dispatchers.IO) { (if (withFiles) everything else google).token(choosesAccount = true) })
      null
    } catch (e: SignInNeeded) {
      e.prompt
    } catch (e: IOException) {
      currentCoroutineContext().ensureActive()
      failed(google.explain(e))
      null
    }
  }

  /** Call with what Google's screen returned. */
  suspend fun finishSignIn(data: Intent?) = unlessLeft {
    val problem = google.signInProblem(data)
    val token = if (problem == null) data?.let(google::chosenToken) else null
    if (token != null) enter(token) else failed(problem ?: "Google returned no access. Try again.")
  }

  /** When the viewer leaves the screen in the middle of it, there has to be a button again the next time. */
  private suspend fun <T> unlessLeft(action: suspend () -> T): T = try {
    action()
  } catch (e: CancellationException) {
    mutableState.update { if (it is AccountState.SignedOut) AccountState.SignedOut() else it }
    throw e
  }

  fun signOut() {
    isLeaving = true
    auth.signOut()
  }

  private suspend fun enter(token: String) = withContext(Dispatchers.IO) {
    try {
      // The rest happens when Firebase reports the new user.
      auth.signInWithCredential(GoogleAuthProvider.getCredential(null, token)).await()
      onSignIn()
    } catch (e: FirebaseException) {
      Log.w("Account", "Not signed in", e)
      if (e is FirebaseAuthInvalidCredentialsException) runCatching { runInterruptible { google.forget(token) } }
      failed(explain(e))
    }
  }

  private fun failed(problem: String) { mutableState.value = AccountState.SignedOut(problem = problem) }

  private fun explain(e: FirebaseException) = when {
    e is FirebaseNetworkException -> "Can't reach Firebase. Check the internet connection."
    (e as? FirebaseAuthException)?.errorCode == "ERROR_OPERATION_NOT_ALLOWED" || "CONFIGURATION_NOT_FOUND" in e.message.orEmpty() ->
      "Signing in with Google is not turned on in this app's Firebase project."
    (e as? FirebaseAuthException)?.errorCode == "ERROR_USER_DISABLED" -> "This account has been turned off in this app's Firebase project."
    e is FirebaseAuthInvalidCredentialsException -> "Firebase did not accept the Google account. Check that the app is registered in the same project for both."
    else -> "Firebase could not sign you in. Try again later."
  }

  private companion object {
    const val ACCOUNT = "openid email profile"
    /** As wide as the largest place for it, in pixels. */
    const val PICTURE = 256
    const val ANSWERED = "has-answered"
    const val VIEWER = "viewer"
  }
}
