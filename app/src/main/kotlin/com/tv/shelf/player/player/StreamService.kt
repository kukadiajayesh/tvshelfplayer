package com.tv.shelf.player.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.tv.shelf.player.R
import com.tv.shelf.player.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps this app alive while another one plays from it. Android would soon pause an app that is out of sight. */
class StreamService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

  override fun onCreate() {
    super.onCreate()
    getSystemService(NotificationManager::class.java)
      .createNotificationChannel(NotificationChannel(CHANNEL, "Playing in another app", NotificationManager.IMPORTANCE_LOW))
    val notification = NotificationCompat.Builder(this, CHANNEL)
      .setSmallIcon(android.R.drawable.ic_media_play)
      .setContentTitle(getString(R.string.app_name))
      .setContentText("Sending the video to another player")
      .setOngoing(true)
      .build()
    try {
      ServiceCompat.startForeground(this, 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    } catch (e: IllegalStateException) {
      // The viewer left at the very same moment. The video plays on for as long as Android lets it.
      Log.w("StreamService", e)
    }
    scope.launch {
      val streams = app.otherPlayers.streams
      // A player in a small window can be on top of this app, so being back here is not enough.
      while (streams.idleMillis < if (app.isInFront && !streams.isConnected) IDLE_IN_FRONT_MS else IDLE_MS) delay(10_000)
      streams.close()
      stopSelf()
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

  override fun onDestroy() {
    super.onDestroy()
    scope.cancel()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private companion object {
    const val CHANNEL = "streams"
    /** Long enough for a dinner in the middle of a film. */
    const val IDLE_MS = 2 * 60 * 60_000L
    /** The viewer is back here, so most likely done with the other player. */
    const val IDLE_IN_FRONT_MS = 60_000L
  }
}
