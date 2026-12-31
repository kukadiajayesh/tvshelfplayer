package com.tv.shelf.player.files

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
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

/** Keeps this app alive while it copies files or converts videos, and shows how far it is. */
class WorkService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

  override fun onCreate() {
    super.onCreate()
    val notifications = getSystemService(NotificationManager::class.java)
    notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Copying and converting", NotificationManager.IMPORTANCE_LOW))
    fun notification(work: Work?) = NotificationCompat.Builder(this, CHANNEL)
      .setSmallIcon(android.R.drawable.stat_sys_download)
      .setContentTitle(work?.task?.doing ?: getString(R.string.app_name))
      .setContentText(work?.current)
      .setProgress(100, ((work?.fraction ?: 0f) * 100).toInt(), work?.fraction == null)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .build()
    try {
      ServiceCompat.startForeground(this, ID, notification(app.explorer.work.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } catch (e: IllegalStateException) {
      // The viewer left at the very same moment. It goes on for as long as Android lets it.
      Log.w("WorkService", e)
    }
    // With the screen off the device would go to sleep in the middle of a film.
    val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tvshelfplayer:work")
    this.awake = awake
    awake.acquire(LONGEST_MS)
    scope.launch {
      while (app.explorer.isBusy) {
        notifications.notify(ID, notification(app.explorer.work.value))
        delay(1_000)
      }
      stopSelf()
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

  /** Android gives an app six hours a day for this. */
  override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

  private var awake: PowerManager.WakeLock? = null

  override fun onDestroy() {
    super.onDestroy()
    awake?.takeIf { it.isHeld }?.release()
    scope.cancel()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private companion object {
    const val CHANNEL = "files"
    const val ID = 2
    /** As long as Android lets an app do this in a day. */
    const val LONGEST_MS = 6 * 60 * 60_000L
  }
}
