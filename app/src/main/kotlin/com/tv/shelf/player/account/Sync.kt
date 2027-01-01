package com.tv.shelf.player.account

import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.MetadataChanges
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed interface SyncStatus {
  /** Something is still on its way, or there is no internet. */
  data object Waiting : SyncStatus
  data object Ready : SyncStatus
  data class Problem(val message: String) : SyncStatus
}

/** Keeps [tables] the same on this device and in the account of the viewer, for as long as [run] runs. */
class Sync(private val tables: List<Table>, private val memory: SharedPreferences) {
  private val meeting = Mutex()
  private val states = mutableMapOf<String, SyncStatus>()
  private val mutableStatus = MutableStateFlow<SyncStatus>(SyncStatus.Waiting)
  val status: StateFlow<SyncStatus> = mutableStatus

  @Synchronized private fun tell(name: String, status: SyncStatus) {
    states[name] = status
    mutableStatus.value = states.values.firstOrNull { it is SyncStatus.Problem }
      ?: if (tables.all { states[it.name] == SyncStatus.Ready }) SyncStatus.Ready else SyncStatus.Waiting
  }

  /** [viewer] is the place of the account in the database. Does not return. */
  suspend fun run(viewer: DocumentReference) = coroutineScope {
    tables.forEach { tell(it.name, SyncStatus.Waiting) }
    tables.forEach { table -> launch(Dispatchers.IO) { keepTrying(table, viewer) } }
  }

  /** Nothing that goes wrong here may end the app. */
  private suspend fun keepTrying(table: Table, viewer: DocumentReference) {
    val name = table.name
    while (true) {
      try {
        meet(viewer)
        keepSame(table, viewer)
      } catch (e: CancellationException) {
        throw e
      } catch (e: FirebaseFirestoreException) {
        Log.w("Sync", name, e)
        // Without the internet it goes on by itself, and right after signing in the database may still be changing accounts.
        tell(name, if (e.code == Code.UNAVAILABLE || e.code == Code.CANCELLED) SyncStatus.Waiting else SyncStatus.Problem(explain(e)))
        delay(if (e.code == Code.UNAVAILABLE || e.code == Code.CANCELLED) SOON_MS else RETRY_MS)
      } catch (e: Exception) {
        Log.w("Sync", name, e)
        tell(name, SyncStatus.Problem("This device could not save what came from your account."))
        delay(RETRY_MS)
      }
    }
  }

  /**
   * A new database is empty, which must not be taken for an account where everything was removed. So each place in it
   * has a mark of its own, and with another mark than the last time nothing counts as removed.
   */
  private suspend fun meet(viewer: DocumentReference) = meeting.withLock {
    // What was sent before signing out, or before something went wrong, may still be on its way.
    viewer.firestore.waitForPendingWrites().await()
    val place = viewer.collection("about").document("database")
    val mark = viewer.firestore.runTransaction { transaction ->
      transaction.get(place).getString("mark") ?: UUID.randomUUID().toString().also { transaction.set(place, mapOf("mark" to it)) }
    }.await()
    if (memory.getString(MARK, null) != mark) {
      tables.forEach { it.forgetBase() }
      memory.edit { putString(MARK, mark) }
    }
  }

  /** What the account has. Not [isLive] without a connection: then it may be old. */
  private class There(val entries: Map<String, Fields>, val unreadable: Set<String>, val isLive: Boolean)

  private suspend fun keepSame(table: Table, viewer: DocumentReference) = coroutineScope {
    val folder = viewer.collection(table.name)
    val there = MutableStateFlow<There?>(null)
    val failure = CompletableDeferred<FirebaseFirestoreException>()
    // Right on the thread of the database: what was just sent has to be in [there] before the sending is over.
    val listener = folder.addSnapshotListener({ it.run() }, MetadataChanges.INCLUDE) { snapshot, problem ->
      if (problem != null) failure.complete(problem)
      // Without a connection it starts with nothing, which does not mean that the account is empty.
      else if (snapshot != null && (there.value != null || !snapshot.metadata.isFromCache)) {
        val entries = snapshot.documents.mapNotNull { document -> document.entry()?.takeIf { table.isValid(document.id, it) }?.let { document.id to it } }.toMap()
        there.value = There(entries, snapshot.documents.map { it.id }.toSet() - entries.keys, isLive = !snapshot.metadata.isFromCache)
      }
    }
    try {
      launch { throw failure.await() }
      var base = table.base
      // Only says that there is something to do. What there is has to be read when it is done, and not a moment before.
      combine(there, table.changes) { now, _ -> now }.conflate().collect { seen ->
        if (seen == null) return@collect
        // What was seen before the connection was lost may be old, and would be sent over what is newer.
        val latest = there.value!!
        if (!latest.isLive) return@collect tell(table.name, SyncStatus.Waiting)
        val now = latest.entries
        val merged = merge(table.read(now), base, now, latest.unreadable, table::pick)
        if (merged.toStore.isNotEmpty()) table.store(merged.toStore) { fileIn(viewer, table, it).get().await().getBlob(FILE)?.toBytes() }
        if (merged.toSend.isNotEmpty()) {
          tell(table.name, SyncStatus.Waiting)
          // Waits for the internet if it has to.
          send(table, viewer, merged.toSend, isThere = now::containsKey)
        }
        // Not before the account has it. If the app ends earlier, the same is done once more the next time.
        if (merged.all != base) {
          table.base = merged.all
          base = table.base
        }
        tell(table.name, if (there.value!!.isLive) SyncStatus.Ready else SyncStatus.Waiting)
        delay(table.restMs)
      }
    } finally {
      listener.remove()
    }
  }

  private suspend fun send(table: Table, viewer: DocumentReference, changes: Map<String, Fields?>, isThere: (String) -> Boolean) {
    val folder: CollectionReference = viewer.collection(table.name)
    val withFile = if (!table.hasFiles) emptySet() else changes.filter { (id, fields) -> fields != null && "link" !in fields && !isThere(id) }.keys
    // Files are large, so each goes alone. The rest goes together.
    (withFile.map { listOf(it) } + (changes.keys - withFile).chunked(PER_BATCH)).forEach { ids ->
      val batch = viewer.firestore.batch()
      ids.forEach { id ->
        val fields = changes[id]
        if (id in withFile) withContext(Dispatchers.IO) { table.fileOf(id) }?.let { batch.set(fileIn(viewer, table, id), mapOf(FILE to Blob.fromBytes(it))) }
        if (fields != null) batch.set(folder.document(id), fields)
        else {
          batch.delete(folder.document(id))
          if (table.hasFiles) batch.delete(fileIn(viewer, table, id))
        }
      }
      batch.commit().await()
    }
  }

  /** Apart from the entry, so that the list can be read without them. */
  private fun fileIn(viewer: DocumentReference, table: Table, id: String) = viewer.collection("${table.name}-files").document(id)

  private fun DocumentSnapshot.entry(): Fields? = data?.takeIf { all -> all.values.all { it is String || it is Long || it is Boolean } }

  private fun explain(e: FirebaseFirestoreException) = when (e.code) {
    Code.PERMISSION_DENIED -> "The database refused this account. Its rules have to be put in place, see the README."
    Code.NOT_FOUND, Code.FAILED_PRECONDITION -> "There is no Firestore database in the Firebase project yet, see the README."
    Code.RESOURCE_EXHAUSTED -> "The database has answered as often as it may today. It goes on tomorrow."
    Code.UNAUTHENTICATED -> "Your account has to be signed in again."
    else -> "The database answered with an error (${e.code})."
  }

  private companion object {
    const val FILE = "bytes"
    const val PER_BATCH = 200
    const val RETRY_MS = 60_000L
    const val SOON_MS = 2_000L
    const val MARK = "database"
  }
}
