package com.tv.shelf.player.player

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.ScaleGestureDetector
import android.view.SurfaceView
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.view.accessibility.CaptioningManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.extractor.metadata.Chapter
import androidx.media3.session.MediaSession
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.tv.shelf.player.R
import com.tv.shelf.player.app
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.episodeName
import com.tv.shelf.player.data.isEpisode
import com.tv.shelf.player.data.isOnGoogleDrive
import com.tv.shelf.player.files.isSound
import com.tv.shelf.player.gdrive.DriveTree
import com.tv.shelf.player.gdrive.SignInNeeded
import com.tv.shelf.player.movies.Films
import com.tv.shelf.player.movies.infoKey
import com.tv.shelf.player.torrent.TorrentException
import com.tv.shelf.player.torrent.isTorrent
import com.tv.shelf.player.ui.LocalCanFrost
import com.tv.shelf.player.ui.LocalLayout
import com.tv.shelf.player.ui.TvShelfPlayerTheme
import com.tv.shelf.player.ui.currentLayout
import com.tv.shelf.player.ui.formatSize
import com.tv.shelf.player.ui.formatTime
import com.tv.shelf.player.ui.isTv
import com.tv.shelf.player.ui.nameAndYear
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegOpener
import kotlin.coroutines.resume
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.yield

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
  private lateinit var playerView: PlayerView
  private lateinit var root: FrameLayout
  private val over = OverFilm()
  private lateinit var all: AllInOne
  /** Runs while the next video is announced. */
  private var countdown: Job? = null
  private var nextIndex = 0
  /** The video still plays its credits meanwhile. */
  private var isInCredits = false
  /** The video whose next one was announced during the credits. Once is enough. */
  private var announcedFor = ""
  private val partMemory by lazy { PartMemory(getSharedPreferences("parts", MODE_PRIVATE)) }
  /** Where the viewer began to skip, until they have been watching again for a while. */
  private var skippedFrom: Long? = null
  private var learnTimer: Job? = null
  /** The button went down to skip the intro, and is not up again yet. */
  private var isOkForPart = false
  /** The same for a finger that wants to see it. */
  private var isTapForPart = false
  private var offeredAt = 0L
  /** Parts of this video the viewer has skipped or wants to see. They are not offered again. */
  private val settled = mutableSetOf<Part>()
  private val tracks by lazy { TrackMemory(getSharedPreferences("tracks", MODE_PRIVATE)) }
  private var player: ExoPlayer? = null
  private var session: MediaSession? = null
  private var queue: List<Video> = emptyList()
  private var currentId = ""
  private var saver: Job? = null
  private var messageTimer: Job? = null
  private var skipBarTimer: Job? = null
  private var watcher: Job? = null
  private var renderers: ChosenRenderers? = null
  private var sources: ChosenSources? = null
  private var events: Events? = null
  /** What could not open the file of this video: the player, and FFmpeg. */
  private var hasUsualFailed = false
  private var hasFfmpegFailed = false
  /** The player has to get its videos again, for another way to open one. */
  private var isReopening = false
  private var restart: Job? = null
  private var skipTimer: Job? = null
  private var lastSkipAt = 0L
  private var hasError = false
  /** Once, for the video the viewer asked to see from the start. */
  private var isFromStart = false
  /** One film after the other only if the viewer says so, unlike episodes. */
  private var isAmongFilms = false
  /** Until then Previous starts the video over, as the message says. */
  private var startsOverUntil = 0L

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    currentId = savedInstanceState?.getString(EXTRA_VIDEO) ?: intent.getStringExtra(EXTRA_VIDEO).orEmpty()
    isFromStart = savedInstanceState == null && intent.getBooleanExtra(EXTRA_FROM_START, false)
    val library = app.library.state.value
    val fromTorrent = app.torrents.queueWith(currentId)
    val inLibrary = library.videos.firstOrNull { it.id == currentId }
    // Anywhere else on a PC, or music.
    val fromFiles = if (inLibrary == null) app.explorer.queueWith(currentId) else emptyList()
    val video = (fromTorrent + fromFiles).firstOrNull { it.id == currentId } ?: inLibrary
    // The list is gone if Android restarted the app in the background; Home will load it again.
    if (video == null) return finish()
    all = AllInOne(library)
    val films = Films(all, app.movies.all.value)
    // In a folder with several copies of a film, the next one is no news to somebody who has just seen it.
    over.isSound = video.isSound
    queue = fromTorrent.ifEmpty { fromFiles }.ifEmpty { null } ?: films.oneEach(all.queueFor(video).filter { it.id == video.id || films.key(it) != films.key(video) })
    if (queue.size == 1 && fromTorrent.isEmpty() && fromFiles.isEmpty()) {
      queue = films.around(video, app.progress.all.value)
      isAmongFilms = queue.size > 1
    }

    // Films are wide. Tablets are big enough to leave it to the viewer.
    if (!isTv && resources.configuration.smallestScreenWidthDp < 600) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
    buildViews()
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowInsetsControllerCompat(window, root).run {
      systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      hide(WindowInsetsCompat.Type.systemBars())
    }
    onBackPressedDispatcher.addCallback(this) {
      if (over.offer != null) return@addCallback settlePart()
      // With a finger the controls go away by a tap, and going back means just that.
      if (isTv && over.isOpen && !hasError && !over.isSound) over.close() else finish()
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putString(EXTRA_VIDEO, currentId)
  }

  override fun onStart() {
    super.onStart()
    app.library.isWatching.value = true
    if (queue.isNotEmpty()) startPlayer()
  }

  override fun onPause() {
    super.onPause()
    // Whoever leaves now does not want the next one to start, neither behind their back nor when they return.
    if (countdown?.isActive == true) leave()
  }

  private fun leave() {
    cancelCountdown()
    finish()
  }

  override fun onStop() {
    super.onStop()
    app.library.isWatching.value = false
    over.skippingTo?.let { player?.seekTo(it) }
    forgetSkip()
    saveProgress()
    saver?.cancel()
    watcher?.cancel()
    restart?.cancel()
    session?.release()
    session = null
    over.player = null
    playerView.player = null
    player?.release()
    player = null
  }

  private fun startPlayer() {
    val renderers = ChosenRenderers(this).also { it.decoding = over.decoding }
    this.renderers = renderers
    val sources = ChosenSources(VideoDataSource.Factory(app.library::open, app.drive, app.torrents))
    this.sources = sources
    openAsWanted()
    isReopening = false
    val movieAudio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
    val player = ExoPlayer.Builder(this, renderers)
      .setMediaSourceFactory(sources)
      .setAudioAttributes(movieAudio, /* handleAudioFocus = */ true)
      .setHandleAudioBecomingNoisy(true)
      .setSeekBackIncrementMs(SEEK_MS)
      .setSeekForwardIncrementMs(SEEK_MS)
      // A TCL TV refuses to follow the frame rate of a film, and Android then keeps asking.
      .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
      // The next video is announced first, but one song simply follows the other.
      .setPauseAtEndOfMediaItems(!over.isSound)
      .build()
    this.player = player
    session = MediaSession.Builder(this, player).build()
    player.addListener(Events(player).also { events = it })
    player.addAnalyticsListener(DecoderListener(over.decoders, renderers::kindOf))
    playerView.player = player
    over.player = player

    val resumeAt = app.progress[currentId]?.takeIf { it.isResumable && !isFromStart }?.positionMs
    isFromStart = false
    player.setMediaItems(queue.map(::mediaItem), queue.indexOfFirst { it.id == currentId }.coerceAtLeast(0), resumeAt ?: 0)
    player.prepare()
    player.play()
    if (over.isSound) over.open()
    if (resumeAt != null) {
      showMessage("Resumed at ${formatTime(resumeAt)}. Press Previous to start over.", RESUME_MESSAGE_MS)
      startsOverUntil = SystemClock.elapsedRealtime() + RESUME_MESSAGE_MS
    }

    saver = lifecycleScope.launch {
      while (true) {
        delay(5_000)
        if (player.isPlaying) saveProgress()
      }
    }
    watcher = lifecycleScope.launch {
      if (queue.first().isTorrent) launch { tellSpeed(player) }
      launch { watchParts(player) }
      watch(player, renderers)
    }
  }

  /** The show that is playing, and what is known of its episode. Null for anything else, where nobody knows what to skip. */
  private fun partsOf(player: ExoPlayer): Pair<String, Parts>? {
    val show = queue.firstOrNull { it.id == currentId }?.let(all::showOf)?.key ?: return null
    val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: return null
    val chapters = player.currentTracks.groups.asSequence().flatMap { group -> (0 until group.length).asSequence().mapNotNull { group.getTrackFormat(it).metadata } }
      .map { metadata -> (0 until metadata.length()).map(metadata::get).filterIsInstance<Chapter>() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    // Without an end of its own, a chapter goes on until the next one.
    val starts = chapters.map { it.startTimeMs }.sorted()
    val named = chapters.mapNotNull { chapter ->
      val end = chapter.endTimeMs.takeIf { it > chapter.startTimeMs } ?: starts.firstOrNull { it > chapter.startTimeMs } ?: duration
      chapter.title?.value?.let { it to Part(chapter.startTimeMs, end) }
    }
    val told = Parts.of(named, duration)
    val learned = partMemory.of(show, duration)
    isIntroKnown = told.intro != null
    // To find out on a TV why nothing is skipped: adb shell setprop log.tag.ShelfParts DEBUG
    if (Log.isLoggable("ShelfParts", Log.DEBUG)) Log.d("ShelfParts", "${chapters.size} chapters $named, learned $learned")
    return show to Parts(told.intro ?: learned.intro, told.creditsAt ?: learned.creditsAt.takeIf { told.credits == null }, told.recap, told.credits)
  }

  /** The file says where the intro is. Otherwise it is where the viewer skipped it in other episodes, which is only about right. */
  private var isIntroKnown = false

  /** Skips the recap and the intro unless the viewer wants to see them, and announces the next episode when the credits begin. */
  private suspend fun watchParts(player: ExoPlayer) {
    while (true) {
      delay(500)
      val parts = if (player.isPlaying && !hasError && countdown == null && over.skippingTo == null) partsOf(player)?.second else null
      val position = player.currentPosition
      offer(if (over.isOpen) null else parts, position)
      val creditsAt = parts?.creditsAt ?: continue
      if (position < creditsAt || announcedFor == currentId || over.isOpen || isAmongFilms || !player.hasNextMediaItem()) continue
      announcedFor = currentId
      countDownToNext(player, isInCredits = true)
    }
  }

  private fun offer(parts: Parts?, position: Long) {
    fun Part.isNow(untilMs: Long = endMs - 3_000) = this !in settled && position in startMs until minOf(untilMs, endMs - 3_000)
    val recap = parts?.recap?.takeIf { it.isNow() }
    val intro = parts?.intro?.takeIf { it.isNow(if (isIntroKnown) it.endMs else it.startMs + INTRO_OFFERED_MS) }
    val part = recap ?: intro ?: parts?.credits?.takeIf { it.isNow() }
    val now = SystemClock.elapsedRealtime()
    if (part == null) over.offer = null
    else if (over.offer?.part != part) {
      offeredAt = now
      over.offer = if (part == recap) SkipOffer("Skip recap", part, SKIP_PART_MS) else if (part == intro) SkipOffer("Skip intro", part, SKIP_PART_MS.takeIf { isIntroKnown }) else SkipOffer("Skip credits", part, SKIP_PART_MS)
    } else if (over.offer?.waitMs?.let { now - offeredAt >= it } == true) skipPart()
  }

  private fun skipPart() {
    val part = over.offer?.part ?: return
    settlePart()
    player?.seekTo(part.endMs)
  }

  /** From now on it plays like the rest of the video. */
  private fun settlePart() {
    over.offer?.let { settled += it.part }
    over.offer = null
  }

  /** Says how the download is going whenever the video has to wait for it. */
  private suspend fun tellSpeed(player: ExoPlayer) {
    while (true) {
      delay(1_000)
      if (player.playbackState != Player.STATE_BUFFERING || hasError || over.skippingTo != null) continue
      val speed = app.torrents.speed()
      // That may have taken a while.
      if (player.playbackState != Player.STATE_BUFFERING || hasError) continue
      val others = if (speed.peers == 1) "1 other" else "${speed.peers} others"
      showMessage(if (speed.peers == 0) "Looking for others who have this video…" else "Downloading from $others, ${formatSize(speed.bytesPerSecond.toLong())} per second", 1_600)
    }
  }

  /** Gets a video going again that stands still for no good reason, see [StuckWatch]. */
  private suspend fun watch(player: ExoPlayer, renderers: ChosenRenderers) {
    val stuck = StuckWatch()
    val picture = PictureWatch()
    var counters: DecoderCounters? = null
    var work = 0
    while (true) {
      delay(1_000)
      val shouldPlay = player.playWhenReady && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE && !hasError && countdown == null &&
        over.skippingTo == null && (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_READY)
      if (over.decoders.isSoundPassedOn && player.isPlaying) renderers.soundPasses(player.audioFormat)
      val before = counters
      counters = player.videoDecoderCounters?.takeIf { over.decoders.picture != null }?.also { it.ensureUpdated() }
      if (counters !== before || counters == null || counters.renderedOutputBufferCount > 0) picture.reset()
      else if (!over.decoders.isPictureByApp && (over.decoding != Decoding.Automatic || canLeaveToFfmpeg(player.videoFormat))) {
        // The first picture comes before the sound starts, so without one that is not to blame.
        if (picture.tick(shouldPlay && (player.playbackState == Player.STATE_READY || player.totalBufferedDuration >= StuckWatch.ENOUGH_MS))) {
          if (over.decoding == Decoding.Automatic) leaveToFfmpeg(player.videoFormat) else backToAutomatic()
        }
        continue
      }
      // After a jump FFmpeg has to work through everything since the last whole picture. On a TV that takes a while, but it gets there.
      val done = counters?.run { queuedInputBufferCount + skippedOutputBufferCount + droppedBufferCount + renderedOutputBufferCount } ?: 0
      val isWorking = over.decoders.isPictureByApp && done != work
      work = done
      val attempt = stuck.tick(shouldPlay && !isWorking, player.currentPosition, player.totalBufferedDuration)
      if (attempt == 0) continue
      Log.w("PlayerActivity", "Stuck at ${player.currentPosition}, attempt $attempt")
      // Starting the TV's sound anew did not help, so do without its Dolby decoder.
      if (attempt > 1) renderers.isSoundStuck = true
      startAnew(player)
    }
  }

  /** Keeps the place, but lets go of the decoders and the sound. The TV needs a moment to put its driver to rest. */
  private suspend fun startAnew(player: ExoPlayer) {
    val chosen = tracks.ordinals(player.currentTracks, player.trackSelectionParameters)
    player.stop()
    delay(600)
    if (isReopening) {
      isReopening = false
      events?.chooseTracksAgain(chosen)
      player.setMediaItems(queue.map(::mediaItem), player.currentMediaItemIndex, player.currentPosition)
    }
    player.prepare()
  }

  /** The one that was chosen last with the button for it, in this video. */
  private var askedDecoding = Decoding.Automatic
  private var decodingTimer: Job? = null

  /** For somebody who presses on to another one: the video only has to start anew for the last of them. */
  private fun decodeWithNext() {
    val next = over.nextDecoding?.let { it.next(it) } ?: over.decoding.next(askedDecoding)
    askedDecoding = next
    over.nextDecoding = next
    showMessage("Decoder: ${next.label}", 1_500)
    decodingTimer?.cancel()
    decodingTimer = lifecycleScope.launch {
      delay(800)
      decodeWith(next)
    }
  }

  private fun decodeWith(decoding: Decoding) {
    decodingTimer?.cancel()
    over.nextDecoding = null
    val player = player ?: return
    if (decoding == over.decoding) return
    over.decoding = decoding
    renderers?.decoding = decoding
    renderers?.hasDeviceFailed = false
    if (decoding == Decoding.HardwarePlus) hasFfmpegFailed = false
    openAsWanted()
    prepareAnew(player)
  }

  /** For a film that has it, and can do without. */
  private fun playInDolbyVision(isOn: Boolean) {
    val player = player ?: return
    renderers?.leavesOutDolbyVision = !isOn
    over.isDolbyVision = isOn
    prepareAnew(player)
  }

  /** HW+ has FFmpeg open the file. Every other choice does so for a file that the player can't open. */
  private val opensWithFfmpeg get() = !hasFfmpegFailed && (over.decoding == Decoding.HardwarePlus || hasUsualFailed)

  private fun openAsWanted() {
    val sources = sources ?: return
    val id = currentId.takeIf { opensWithFfmpeg }
    if (sources.withFfmpeg != id) isReopening = true
    sources.withFfmpeg = id
    over.decoders.isOpenedByApp = id != null
  }

  /** After a file could not be opened or read on. Returns false if everything was tried. */
  private fun openOtherwise(): Boolean {
    val player = player ?: return false
    if (opensWithFfmpeg) {
      hasFfmpegFailed = true
      if (over.decoding != Decoding.HardwarePlus) return false
      backToAutomatic()
      return true
    }
    if (hasUsualFailed || hasFfmpegFailed) return false
    Log.w("PlayerActivity", "Leaves the file to FFmpeg")
    hasUsualFailed = true
    openAsWanted()
    prepareAnew(player)
    return true
  }

  private fun prepareAnew(player: ExoPlayer) {
    restart?.cancel()
    restart = lifecycleScope.launch {
      // The player may be in the middle of telling about something.
      yield()
      startAnew(player)
    }
  }

  /** What the viewer chose does not work for this video. */
  private fun backToAutomatic() {
    val chosen = over.decoding.label
    decodeWith(Decoding.Automatic)
    showMessage("$chosen can't play this video. Back to automatic.", 5_000)
  }

  private fun canLeaveToFfmpeg(format: Format?) = over.decoding == Decoding.Automatic && format != null && renderers?.run { !hasDeviceFailed && canFfmpeg(format) } == true

  /** Lets FFmpeg go on with a picture that the device could not decode. Returns false if that is no way out. */
  private fun leaveToFfmpeg(format: Format?): Boolean {
    val player = player ?: return false
    val renderers = renderers ?: return false
    if (!canLeaveToFfmpeg(format)) return false
    Log.w("PlayerActivity", "The device can't decode ${Format.toLogString(format)}")
    renderers.hasDeviceFailed = true
    prepareAnew(player)
    showMessage("This device can't decode the picture. The app does it now, which may be less smooth.", 6_000)
    return true
  }

  private fun mediaItem(video: Video): MediaItem = MediaItem.Builder()
    .setMediaId(video.id)
    .setUri(VideoDataSource.uri(video, video.path))
    .setMediaMetadata(MediaMetadata.Builder().setTitle(video.title.name).build())
    .setSubtitleConfigurations(video.subtitles.map { subtitle ->
      MediaItem.SubtitleConfiguration.Builder(VideoDataSource.uri(video, subtitle.path))
        .setMimeType(
          when (subtitle.path.substringAfterLast('.').lowercase()) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "vtt" -> MimeTypes.TEXT_VTT
            else -> MimeTypes.TEXT_SSA
          }
        )
        .setLabel(subtitle.label)
        .build()
    })
    .build()

  private fun saveProgress() {
    val player = player ?: return
    // After an error or at the very start the position means nothing.
    if (player.playbackState != Player.STATE_READY && player.playbackState != Player.STATE_BUFFERING) return
    val id = player.currentMediaItem?.mediaId ?: return
    app.progress.save(id, player.currentPosition, player.duration)
  }

  private inner class Events(private val player: ExoPlayer) : Player.Listener {
    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
      cancelCountdown()
      val id = mediaItem?.mediaId ?: return
      val isNew = id != currentId
      currentId = id
      if (isNew) {
        settled.clear()
        decodingTimer?.cancel()
        over.nextDecoding = null
        askedDecoding = Decoding.Automatic
        over.offer = null
        over.isDolbyVision = null
        // The next video has its decoder already if it had been made ready with the other choice.
        if (renderers?.leavesOutDolbyVision == true) {
          renderers?.leavesOutDolbyVision = false
          isReopening = true
        }
      }
      // Chosen for one video only.
      if (isNew) {
        hasUsualFailed = false
        hasFfmpegFailed = false
        val hadDeviceFailed = renderers?.hasDeviceFailed == true
        if (over.decoding != Decoding.Automatic) decodeWith(Decoding.Automatic) else {
          renderers?.hasDeviceFailed = false
          openAsWanted()
          if (hadDeviceFailed || isReopening) prepareAnew(player)
        }
      }
      val (name, about) = queue.firstOrNull { it.id == currentId }?.let(::describe) ?: return
      over.name = name
      over.about = about
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
      // Going back into the video, with whatever button or app, is an answer to the countdown too.
      if (reason != Player.DISCONTINUITY_REASON_SEEK) return
      cancelCountdown()
      // Wherever the player has gone now counts, not where skipping would have led.
      forgetSkip()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
      // The credits still play. Whoever pauses them wants to stay.
      if (playWhenReady || isInCredits && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) cancelCountdown()
      if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM || !player.hasNextMediaItem()) return
      player.currentMediaItem?.let { markWatched(it, player.duration) }
      // The credits were shorter than the countdown, which goes on.
      if (countdown != null) {
        isInCredits = false
        over.next?.stop = STOP_HERE
      }
      else if (isAmongFilms) finish() else countDownToNext(player)
    }

    /** The video whose tracks were chosen already. After that they are the viewer's. */
    private var chosenFor: String? = null
    /** The same tracks are others when somebody else takes the file apart. */
    fun chooseTracksAgain(before: Map<Int, Ordinal>) {
      chosenFor = null
      chosenBefore = before
    }
    private var chosenBefore = emptyMap<Int, Ordinal>()

    override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) = tracks.changed(parameters)

    override fun onIsPlayingChanged(isPlaying: Boolean) {
      if (!isPlaying) saveProgress()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
      if (playbackState == Player.STATE_READY && hasError) {
        hasError = false
        hideMessage()
      }
      if (playbackState == Player.STATE_ENDED) {
        player.currentMediaItem?.let { markWatched(it, player.duration) }
        finish()
      }
    }

    override fun onTracksChanged(tracks: Tracks) {
      val id = player.currentMediaItem?.mediaId
      if (!tracks.isEmpty && chosenFor != id) {
        chosenFor = id
        player.trackSelectionParameters = this@PlayerActivity.tracks.apply(tracks, player.trackSelectionParameters, chosenBefore)
        chosenBefore = emptyMap()
      }
      // None for a moment while it starts anew, and the button should not go for that.
      if (!tracks.isEmpty) {
        val picture = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.getTrackFormat(0)
        over.isDolbyVision = if (renderers?.hasBoth(picture) == true) renderers?.leavesOutDolbyVision == false else null
      }
      over.plainHdr = if ("hdr10+" in id.orEmpty().lowercase() || "hdr10plus" in id.orEmpty().lowercase()) "HDR10+" else "HDR10"
      val unsupported = listOf(C.TRACK_TYPE_VIDEO to "picture", C.TRACK_TYPE_AUDIO to "sound")
        .filter { (type, _) -> tracks.containsType(type) && !tracks.isTypeSupported(type, true) }
        .map { it.second }
      if (unsupported.isNotEmpty() && over.decoding != Decoding.Automatic) backToAutomatic()
      else if (unsupported.isNotEmpty()) showMessage("This device can't play this video's ${unsupported.joinToString(" or ")} format.", 8_000)
    }

    override fun onPlayerError(error: PlaybackException) {
      // The viewer is on the way to the next one already.
      if (countdown != null) return
      if (error is ExoPlaybackException && renderers?.leaveSoundToFfmpeg(error) == true) {
        Log.w("PlayerActivity", "The device can't play the sound ${Format.toLogString(error.rendererFormat)}")
        return prepareAnew(player)
      }
      if (over.decoding != Decoding.Automatic && error.errorCode in 4000..4999) return backToAutomatic()
      if (error.errorCode in 4000..4999 && error is ExoPlaybackException && !ChosenRenderers.isFfmpeg(error) && leaveToFfmpeg(error.rendererFormat)) return
      val causes = generateSequence<Throwable>(error) { it.cause }.take(20).toList()
      val isConnection = error.errorCode in 2000..2999 && error.errorCode !in OPENING_FAILED || causes.any { it is FfmpegOpener.InputLost }
      if (error.errorCode in OPENING_FAILED && causes.none { it is FfmpegOpener.InputLost } && openOtherwise()) return
      hasError = true
      over.close()
      val needsSignIn = causes.any { it is SignInNeeded }
      val video = queue.firstOrNull { it.id == currentId }
      val hasDriveCopy = isConnection && video?.isOnGoogleDrive == false && AllInOne(app.library.state.value).copyOf(video) != null
      if (hasDriveCopy) app.library.markUnreachable(video)
      showMessage(
        if (hasDriveCopy) "The PC is not answering. Press Back and choose this video again to play it from Google Drive."
        else if (needsSignIn) "Google Drive needs you to sign in again. Press Back to do that."
        else if (video?.isTorrent == true && isConnection) causes.firstOrNull { it is TorrentException }?.message ?: "The download has stopped. Press Back and open the torrent again."
        else if (isConnection) "Lost the connection to ${if (currentId.startsWith(DriveTree.SHARE)) "Google Drive" else "the PC"}. ${if (isTv) "Press OK" else "Tap"} to try again."
        else "This device can't play this file. It may be damaged, still downloading, or in an unsupported format.",
        durationMs = null,
      )
    }

    private fun markWatched(item: MediaItem, endMs: Long) = app.progress.save(item.mediaId, endMs, endMs)
  }

  /** Left and right skip straight away; the on-screen controls only take over once they are visible. */
  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    val player = player ?: return super.dispatchKeyEvent(event)
    val isDown = event.action == KeyEvent.ACTION_DOWN
    val isOk = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
    if (countdown?.isActive == true) {
      // Everything else belongs to the two buttons.
      when (event.keyCode) {
        KeyEvent.KEYCODE_BACK -> return true.also { if (!isDown) { if (isInCredits) watchCredits() else leave() } }
        KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> return true.also { if (!isDown) { if (isInCredits) player.pause() else leave() } }
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> return true.also { if (!isDown) { if (isInCredits) player.pause() else playNext(player) } }
        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_NEXT -> return true.also { if (!isDown) playNext(player) }
      }
      return super.dispatchKeyEvent(event)
    }
    if (hasError) {
      if (event.keyCode == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
      if (isOk && isDown && event.repeatCount == 0) tryAgain(player)
      return true
    }
    if (isMediaKey(event.keyCode)) {
      if (isDown) onMediaKey(player, event)
      return true
    }
    if (isOk && isDown && event.repeatCount == 0) isOkForPart = false
    if (isOk && isOkForPart) return true.also { if (!isDown) isOkForPart = false }
    if (over.isOpen) {
      if (isDown) over.stay()
      return super.dispatchKeyEvent(event)
    }
    if (isOk && isDown && event.repeatCount == 0 && over.offer != null) {
      isOkForPart = true
      skipPart()
      return true
    }
    when (event.keyCode) {
      KeyEvent.KEYCODE_DPAD_LEFT -> if (isDown) skip(player, -1, event.repeatCount)
      KeyEvent.KEYCODE_DPAD_RIGHT -> if (isDown) skip(player, 1, event.repeatCount)
      KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (isDown) over.open()
      else -> {
        if (!isOk) return super.dispatchKeyEvent(event)
        if (isDown && event.repeatCount == 0) {
          if (player.playWhenReady) player.pause() else player.play()
          // On letting go. Opened now, the button that gets the focus would take that for a press.
        } else if (!isDown) over.open()
      }
    }
    return true
  }

  private fun isMediaKey(code: Int) = when (code) {
    KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK,
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> true
    else -> false
  }

  private fun onMediaKey(player: ExoPlayer, event: KeyEvent) {
    // Only skipping goes on while a button is held.
    when (event.keyCode) {
      KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> return skip(player, 1, event.repeatCount)
      KeyEvent.KEYCODE_MEDIA_REWIND -> return skip(player, -1, event.repeatCount)
    }
    if (event.repeatCount > 0) return
    when (event.keyCode) {
      KeyEvent.KEYCODE_MEDIA_PLAY -> player.play()
      KeyEvent.KEYCODE_MEDIA_PAUSE -> player.pause()
      KeyEvent.KEYCODE_MEDIA_NEXT -> step(player, 1)
      KeyEvent.KEYCODE_MEDIA_PREVIOUS -> step(player, -1)
      else -> if (player.playWhenReady) player.pause() else player.play()
    }
    over.open()
  }

  /** Goes to the next video or the one before, to where the viewer stopped in it. Before the first one is its own start. */
  private fun step(player: ExoPlayer, direction: Int) {
    if (direction > 0 && player.duration != C.TIME_UNSET) {
      val left = player.duration - player.currentPosition
      if (Parts.looksLikeCredits(left, player.duration)) queue.firstOrNull { it.id == currentId }?.let(all::showOf)?.let { partMemory.skippedCredits(it.key, left) }
    }
    val index = player.currentMediaItemIndex + direction
    val startsOver = direction < 0 && (index < 0 || SystemClock.elapsedRealtime() < startsOverUntil)
    startsOverUntil = 0
    if (startsOver) return player.seekTo(0)
    // As everywhere with music, the song starts over first.
    if (over.isSound) return if (direction > 0) player.seekToNextMediaItem() else player.seekToPrevious()
    val video = queue.getOrNull(index) ?: return
    saveProgress()
    val resumeAt = app.progress[video.id]?.takeIf { it.isResumable }?.positionMs
    player.seekTo(index, resumeAt ?: 0)
    player.play()
    if (resumeAt != null) showMessage("Resumed at ${formatTime(resumeAt)}", RESUME_MESSAGE_MS)
  }

  private fun tryAgain(player: ExoPlayer) {
    showMessage("Trying again…", durationMs = null)
    // The file may be complete by now.
    hasUsualFailed = false
    hasFfmpegFailed = false
    openAsWanted()
    if (isReopening) prepareAnew(player) else player.prepare()
    player.play()
  }

  private var isSkipTap = false

  /** Two taps on the left or right third skip, as in other players. One tap shows the controls. */
  private val taps by lazy {
    GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
      private var hadControls = false

      override fun onDown(e: MotionEvent): Boolean {
        hadControls = over.isOpen
        return true
      }

      override fun onDoubleTap(e: MotionEvent): Boolean {
        val player = player ?: return false
        val direction = if (e.x < root.width / 3f) -1 else if (e.x > root.width * 2 / 3f) 1 else return false
        // With the controls in view the taps may be meant for one of them.
        if (hadControls || hasError || countdown != null) return false
        isSkipTap = true
        over.close()
        skip(player, direction, repeatCount = 0)
        return true
      }
    })
  }

  private var isPinching = false
  private val pinch by lazy {
    ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
      override fun onScale(detector: ScaleGestureDetector): Boolean {
        over.size.zoomTo(over.size.zoom * detector.scaleFactor)
        showMessage(over.size.name, 1_200)
        return true
      }
    }).apply {
      // Two taps skip.
      isQuickScaleEnabled = false
    }
  }

  /** Two fingers change the size of the film. From the second one on nothing else gets to see them. */
  private fun pinched(event: MotionEvent): Boolean {
    if (countdown != null) return false
    pinch.onTouchEvent(event)
    if (!isPinching && event.pointerCount > 1) {
      isPinching = true
      val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
      taps.onTouchEvent(cancel)
      super.dispatchTouchEvent(cancel)
      cancel.recycle()
    }
    if (!isPinching) return false
    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
      isPinching = false
      over.size.snap()
      showMessage(over.size.name, 1_200)
    }
    return true
  }

  override fun dispatchTouchEvent(event: MotionEvent): Boolean {
    val player = player ?: return super.dispatchTouchEvent(event)
    if (hasError) {
      if (event.actionMasked == MotionEvent.ACTION_UP) tryAgain(player)
      return true
    }
    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
      isTapForPart = over.offer != null && !over.offerPlace.contains(Offset(event.x, event.y))
      if (isTapForPart) settlePart()
    }
    if (isTapForPart) return true
    if (pinched(event)) return true
    taps.onTouchEvent(event)
    if (over.isOpen) over.stay()
    if (isSkipTap) {
      // The controls must not see any of the second tap: under the finger may be one of the buttons or the time bar.
      if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) isSkipTap = false
      return true
    }
    return super.dispatchTouchEvent(event)
  }

  private fun countDownToNext(player: ExoPlayer, isInCredits: Boolean = false) {
    this.isInCredits = isInCredits
    forgetSkip()
    nextIndex = player.nextMediaItemIndex
    val next = queue.getOrNull(nextIndex) ?: return
    hideMessage()
    over.close()
    val (name, about) = describe(next)
    val movies = app.movies.all.value
    over.secondsLeft = NEXT_SECONDS
    over.next = Upcoming(
      if (next.isEpisode) "Next episode" else "Next video", name, about, next, movies[all.showOf(next)?.infoKey ?: next.infoKey]?.backdrop, NEXT_SECONDS,
      onPlay = { playNext(player) }, onStop = { if (this.isInCredits) watchCredits() else leave() }, if (isInCredits) "Watch the credits" else STOP_HERE,
    )
    countdown = lifecycleScope.launch {
      for (seconds in NEXT_SECONDS downTo 1) {
        over.secondsLeft = seconds
        delay(1_000)
      }
      playNext(player)
    }
  }

  /** What to call [video], and what it belongs to. */
  private fun describe(video: Video): Pair<String, String> {
    val movies = app.movies.all.value
    val show = all.showOf(video)
    if (show == null) {
      val (name, year) = nameAndYear(video, movies[video.infoKey])
      return name to year.orEmpty()
    }
    val episode = show.episodes.first { it.video.id == video.id }
    val showName = movies[show.infoKey]?.title ?: show.name
    val place = if (episode.season == 0) "special ${episode.number}" else "season ${episode.season}, episode ${episode.number}"
    return (video.episodeName ?: "Episode ${episode.number}") to "$showName, $place"
  }

  private fun playNext(player: ExoPlayer) {
    // Only once, and to the one that was announced, wherever the player is by now.
    if (countdown == null) return
    // What is left of it are only the credits.
    if (isInCredits) player.duration.takeIf { it != C.TIME_UNSET }?.let { app.progress.save(currentId, it, it) }
    cancelCountdown()
    if (player.playbackState == Player.STATE_IDLE) player.prepare()
    player.seekToDefaultPosition(nextIndex)
    player.play()
  }

  /** Stays with this episode. If the app only guessed where the credits begin, it was wrong. */
  private fun watchCredits() {
    cancelCountdown()
    player?.run { if (playbackState == Player.STATE_IDLE) prepare() }
    queue.firstOrNull { it.id == currentId }?.let(all::showOf)?.let { partMemory.forgetCredits(it.key) }
  }

  private fun cancelCountdown() {
    val running = countdown ?: return
    countdown = null
    running.cancel()
    over.next = null
  }

  private fun skip(player: ExoPlayer, direction: Int, repeatCount: Int) {
    val duration = player.duration
    if (duration == C.TIME_UNSET || !player.isCurrentMediaItemSeekable) return
    // Holding the button covers a whole film without taking minutes.
    val step = if (repeatCount > 10) SEEK_MS * 3 else SEEK_MS
    val target = ((over.skippingTo ?: player.currentPosition) + direction * step).coerceIn(0, (duration - 1_000).coerceAtLeast(0))
    learnFrom(player.currentPosition, target, duration)
    // One skip happens at once. Of several in a row only the last does: starting the sound anew for each of them
    // is more than the Dolby driver of some TVs can take.
    val now = SystemClock.elapsedRealtime()
    val isFirst = over.skippingTo == null && now - lastSkipAt > SKIPS_APART_MS
    lastSkipAt = now
    skipTimer?.cancel()
    if (isFirst) player.seekTo(target) else {
      over.skippingTo = target
      skipTimer = lifecycleScope.launch {
        delay(SKIP_WAIT_MS)
        player.seekTo(target)
        forgetSkip()
      }
    }
    // The controls show the time themselves.
    if (over.isOpen) return over.stay()
    over.skip = Skip(target, duration)
    skipBarTimer?.cancel()
    skipBarTimer = lifecycleScope.launch {
      delay(SKIP_SHOWN_MS)
      over.skip = null
    }
  }

  /** Somebody who skips a minute or two near the beginning of an episode may have skipped the intro. */
  private fun learnFrom(position: Long, target: Long, duration: Long) {
    val show = queue.firstOrNull { it.id == currentId }?.let(all::showOf)?.key ?: return
    val from = skippedFrom ?: position.also { skippedFrom = it }
    val id = currentId
    learnTimer?.cancel()
    learnTimer = lifecycleScope.launch {
      delay(LEARN_AFTER_MS)
      skippedFrom = null
      val part = Part(from, target)
      if (id == currentId && Parts.looksLikeIntro(part, duration)) partMemory.skippedIntro(show, part)
    }
  }

  private fun forgetSkip() {
    skipTimer?.cancel()
    over.skippingTo = null
  }

  private fun showMessage(text: String, durationMs: Long?) {
    messageTimer?.cancel()
    over.message = text
    if (durationMs != null) messageTimer = lifecycleScope.launch {
      delay(durationMs)
      over.message = null
    }
  }

  private fun hideMessage() {
    messageTimer?.cancel()
    over.message = null
  }

  private fun buildViews() {
    playerView = PlayerView(this).apply {
      keepScreenOn = true
      useController = false
      // Unless the song brings a picture of its own.
      if (over.isSound) defaultArtwork = getDrawable(R.drawable.sound)
      setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
      findViewById<ProgressBar>(androidx.media3.ui.R.id.exo_buffering)?.run {
        indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
        // Android has another picture for those who switched off animations.
        if (ValueAnimator.areAnimatorsEnabled()) indeterminateDrawable = getDrawable(R.drawable.loading)
      }
      // As on YouTube, whose font is the one of Android, but with an outline instead of a box behind it. Who has chosen a look in the settings of Android gets that.
      if (getSystemService(CaptioningManager::class.java)?.isEnabled != true) subtitleView?.setStyle(
        CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, Typeface.create("sans-serif-medium", Typeface.NORMAL)),
      )
      // It shrinks towards the corner, see moveAside.
      pivotX = 0f
      pivotY = 0f
      // Zoomed in, the film goes beyond its frame, over the black bars. The subtitles in there stay as they are.
      clipChildren = false
      (videoSurfaceView?.parent as? ViewGroup)?.run {
        clipChildren = false
        addOnLayoutChangeListener { frame, _, _, _, _, _, _, _, _ ->
          if (frame.width > 0 && frame.height > 0) over.size.full = maxOf(root.width / frame.width.toFloat(), root.height / frame.height.toFloat()).coerceAtLeast(1f)
        }
      }
    }
    fun layer(content: @Composable () -> Unit) = ComposeView(this).apply {
      setContent {
        TvShelfPlayerTheme {
          // Glass over a film needs stills of it. On a TCL TV taking one stops the graphics chip from drawing anything more over a film, so the controls never showed.
          CompositionLocalProvider(LocalLayout provides currentLayout(isTv), LocalCanFrost provides (LocalCanFrost.current && !isTv), content = content)
        }
      }
    }
    root = FrameLayout(this).apply {
      setBackgroundColor(Color.BLACK)
      val full = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
      addView(layer { BehindFilm(over) }, full)
      addView(playerView, full)
      addView(layer { OverFilmScreen(over, onSkip = { direction, repeatCount -> player?.let { skip(it, direction, repeatCount) } }, onStep = { direction -> player?.let { step(it, direction) } }, onDecoding = ::decodeWith, onNextDecoding = ::decodeWithNext, onDolbyVision = ::playInDolbyVision, onSay = { showMessage(it, 1_500) }, onSkipPart = ::skipPart, onAside = ::moveAside, onSubtitles = ::liftSubtitles, onZoom = ::zoomFilm, still = ::filmShot) }, full)
    }
    setContentView(root)
  }

  /** Moves the subtitles out of the way of the controls: 0 is where they belong, 1 is just above [controlsTop]. */
  private fun liftSubtitles(lift: Float, controlsTop: Float) {
    val view = playerView.subtitleView ?: return
    val normal = SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
    if (view.height == 0 || lift == 0f) return view.setBottomPaddingFraction(normal)
    // They are measured from the bottom of the film, which may have black bars below it.
    val bottom = IntArray(2).also(view::getLocationInWindow)[1] - IntArray(2).also(root::getLocationInWindow)[1] + view.height
    val above = ((bottom - controlsTop) / view.height + 0.02f).coerceIn(normal, 0.8f)
    view.setBottomPaddingFraction(normal + (above - normal) * lift)
  }

  private fun zoomFilm(zoom: Float) {
    val film = playerView.videoSurfaceView ?: return
    film.scaleX = zoom
    film.scaleY = zoom
  }

  private suspend fun filmShot(): FilmShot? {
    val view = playerView.videoSurfaceView as? SurfaceView ?: return null
    if (!view.holder.surface.isValid || view.width == 0) return null
    val picture = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
    val isTaken = suspendCancellableCoroutine { result ->
      try {
        PixelCopy.request(view, picture, { if (result.isActive) result.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
      } catch (_: IllegalArgumentException) {
        // The surface went away just now.
        result.resume(false)
      }
    }
    if (!isTaken) return null
    val at = IntArray(2).also(view::getLocationInWindow)
    val from = IntArray(2).also(root::getLocationInWindow)
    val (x, y) = (at[0] - from[0]).toFloat() to (at[1] - from[1]).toFloat()
    return FilmShot(picture, Rect(x, y, x + view.width * view.scaleX, y + view.height * view.scaleY))
  }

  /** Makes the film step aside for what comes next: 0 fills the screen, 1 is small in the upper right corner. */
  private fun moveAside(share: Float) {
    val density = resources.displayMetrics.density
    val scale = 1 - 0.65f * share
    playerView.scaleX = scale
    playerView.scaleY = scale
    playerView.translationX = share * (root.width * 0.65f - 48 * density)
    playerView.translationY = share * 36 * density
  }

  companion object {
    private const val EXTRA_VIDEO = "video"
    private const val EXTRA_FROM_START = "from-start"
    private const val SEEK_MS = 10_000L
    private const val SKIPS_APART_MS = 1_000L
    private const val SKIP_WAIT_MS = 350L
    private const val SKIP_SHOWN_MS = 1_500L
    private const val STOP_HERE = "Stop here"
    /** After that OK pauses again. */
    private const val INTRO_OFFERED_MS = 15_000L
    /** Long enough to say no. */
    private const val SKIP_PART_MS = 6_000L
    private const val LEARN_AFTER_MS = 5_000L
    private const val RESUME_MESSAGE_MS = 5_000L
    private const val NEXT_SECONDS = 10
    /** The last one is for a file that is not complete yet: its table of contents may be at the end. */
    private val OPENING_FAILED = setOf(
      PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
      PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
    )

    fun intent(context: Context, video: Video, isFromStart: Boolean = false): Intent =
      Intent(context, PlayerActivity::class.java).putExtra(EXTRA_VIDEO, video.id).putExtra(EXTRA_FROM_START, isFromStart)
        // Two quick taps on "Play" must not open two players on top of each other.
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
  }
}
