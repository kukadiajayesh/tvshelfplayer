package com.harvi.pcvideos

import android.app.Application
import android.content.Context
import com.harvi.pcvideos.data.ConfigStore
import com.harvi.pcvideos.data.LibraryRepository
import com.harvi.pcvideos.data.ProgressStore
import com.harvi.pcvideos.data.ThumbnailLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class PcVideosApp : Application() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  val library by lazy { LibraryRepository(ConfigStore(this), scope) }
  val progress by lazy { ProgressStore(this) }
  val thumbnails by lazy { ThumbnailLoader(cacheDir.resolve("thumbnails")) { library.smb } }
}

val Context.app get() = applicationContext as PcVideosApp
