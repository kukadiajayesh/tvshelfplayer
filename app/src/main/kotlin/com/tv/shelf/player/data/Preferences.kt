package com.tv.shelf.player.data

import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Emits once at the start and after every change, whoever made it. */
fun SharedPreferences.changes(): Flow<Unit> = callbackFlow {
  val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
  registerOnSharedPreferenceChangeListener(listener)
  trySend(Unit)
  awaitClose { unregisterOnSharedPreferenceChangeListener(listener) }
}.conflate()
