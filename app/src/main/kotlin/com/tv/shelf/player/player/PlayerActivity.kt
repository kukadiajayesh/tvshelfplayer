package com.tv.shelf.player.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.ui.PlayerView
import com.tv.shelf.player.app
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.isEpisode
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.isOnGoogleDrive
import com.tv.shelf.player.gdrive.DriveTree
import com.tv.shelf.player.gdrive.GoogleDrive
import com.tv.shelf.player.movies.Films
import com.tv.shelf.player.movies.infoKey
import com.tv.shelf.player.ui.formatTime
import com.tv.shelf.player.ui.isTv
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
  private lateinit var playerView: PlayerView
  private lateinit var titleView: TextView
  private lateinit var messageView: TextView
  private lateinit var nextUp: NextUp
  /** Runs while the panel for the next video is there. */
  private var countdown: Job? = null
  private var nextIndex = 0
  private val tracks by lazy { TrackMemory(getSharedPreferences("tracks", MODE_PRIVATE)) }
  private var player: ExoPlayer? = null
  private var session: MediaSession? = null
  private var queue: List<Video> = emptyList()
  private var currentId = ""
  private var saver: Job? = null
  private var messageTimer: Job? = null
  private var hasError = false

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    currentId = savedInstanceState?.getString(EXTRA_VIDEO) ?: intent.getStringExtra(EXTRA_VIDEO).orEmpty()
    val library = app.everything.value
    val video = library.videos.firstOrNull { it.id == currentId }
    // The list is gone if Android restarted the app in the background; Home will load it again.
    if (video == null) return finish()
    val all = AllInOne(library)
    val films = Films(all, app.movies.all.value)
    // In a folder with several copies of a film, the next one is no news to somebody who has just seen it.
    queue = films.oneEach(all.queueFor(video).filter { it.id == video.id || films.key(it) != films.key(video) })

    // Films are wide. Tablets are big enough to leave it to the viewer.
    if (!isTv && resources.configuration.smallestScreenWidthDp < 600) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
    buildViews()
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowInsetsControllerCompat(window, playerView).run {
      systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      hide(WindowInsetsCompat.Type.systemBars())
    }
    onBackPressedDispatcher.addCallback(this) {
      // With a finger the controls go away by a tap, and going back means just that.
      if (isTv && playerView.isControllerFullyVisible && !hasError) playerView.hideController() else finish()
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putString(EXTRA_VIDEO, currentId)
  }

  override fun onStart() {
    super.onStart()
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
    saveProgress()
    saver?.cancel()
    session?.release()
    session = null
    playerView.player = null
    player?.release()
    player = null
  }

  private fun startPlayer() {
    val renderers = DefaultRenderersFactory(this)
      // The TV's own decoders first, then FFmpeg for the audio formats it lacks (often DTS, AC3, TrueHD).
      .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
      .setEnableDecoderFallback(true)
    val movieAudio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
    val player = ExoPlayer.Builder(this, renderers)
      .setMediaSourceFactory(DefaultMediaSourceFactory(VideoDataSource.Factory(app.library::open, app.drive)))
      .setAudioAttributes(movieAudio, /* handleAudioFocus = */ true)
      .setHandleAudioBecomingNoisy(true)
      .setSeekBackIncrementMs(SEEK_MS)
      .setSeekForwardIncrementMs(SEEK_MS)
      .setPauseAtEndOfMediaItems(true)
      .build()
    this.player = player
    session = MediaSession.Builder(this, player).build()
    player.addListener(Events(player))
    playerView.player = player

    val resumeAt = app.progress[currentId]?.takeIf { it.isResumable }?.positionMs
    player.setMediaItems(queue.map(::mediaItem), queue.indexOfFirst { it.id == currentId }.coerceAtLeast(0), resumeAt ?: 0)
    player.prepare()
    player.play()
    if (resumeAt != null) showMessage("Resumed at ${formatTime(resumeAt)}. Press ⏮ to start over.", RESUME_MESSAGE_MS)

    saver = lifecycleScope.launch {
      while (true) {
        delay(5_000)
        if (player.isPlaying) saveProgress()
      }
    }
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
      currentId = mediaItem?.mediaId ?: return
      titleView.text = mediaItem.mediaMetadata.title
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
      // Going back into the video, with whatever button or app, is an answer to the countdown too.
      if (reason == Player.DISCONTINUITY_REASON_SEEK) cancelCountdown()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
      if (playWhenReady) cancelCountdown()
      if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM || !player.hasNextMediaItem()) return
      player.currentMediaItem?.let { markWatched(it, player.duration) }
      countDownToNext(player)
    }

    /** The video whose tracks were chosen already. After that they are the viewer's. */
    private var chosenFor: String? = null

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
        player.trackSelectionParameters = this@PlayerActivity.tracks.apply(tracks, player.trackSelectionParameters)
      }
      val unsupported = listOf(C.TRACK_TYPE_VIDEO to "picture", C.TRACK_TYPE_AUDIO to "sound")
        .filter { (type, _) -> tracks.containsType(type) && !tracks.isTypeSupported(type, true) }
        .map { it.second }
      if (unsupported.isNotEmpty()) showMessage("This device can't play this video's ${unsupported.joinToString(" or ")} format.", 8_000)
    }

    override fun onPlayerError(error: PlaybackException) {
      hasError = true
      playerView.hideController()
      val isConnection = error.errorCode in 2000..2999
      val needsSignIn = generateSequence<Throwable>(error) { it.cause }.take(20).any { it is GoogleDrive.SignInNeeded }
      val video = queue.firstOrNull { it.id == currentId }
      val hasDriveCopy = isConnection && video?.isOnGoogleDrive == false && AllInOne(app.everything.value).copyOf(video) != null
      if (hasDriveCopy) app.library.markUnreachable(video)
      showMessage(
        if (hasDriveCopy) "The PC is not answering. Press Back and choose this video again to play it from Google Drive."
        else if (needsSignIn) "Google Drive needs you to sign in again. Press Back to do that."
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
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> return true.also { if (!isDown) leave() }
        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT -> return true.also { if (!isDown) playNext(player) }
      }
      return nextUp.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
    }
    if (hasError) {
      if (event.keyCode == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
      if (isOk && isDown && event.repeatCount == 0) tryAgain(player)
      return true
    }
    if (!playerView.isControllerFullyVisible) {
      val direction = when (event.keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> -1
        KeyEvent.KEYCODE_DPAD_RIGHT -> 1
        else -> 0
      }
      if (direction != 0) {
        if (isDown) skip(player, direction, event.repeatCount)
        return true
      }
      if (isOk) {
        if (isDown && event.repeatCount == 0) {
          if (player.playWhenReady) player.pause() else player.play()
          playerView.showController()
        }
        return true
      }
    }
    return super.dispatchKeyEvent(event)
  }

  private fun tryAgain(player: ExoPlayer) {
    showMessage("Trying again…", durationMs = null)
    player.prepare()
    player.play()
  }

  private var isSkipTap = false

  /** Two taps on the left or right third skip, as in other players. One tap shows the controls. */
  private val taps by lazy {
    GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
      private var hadControls = false

      override fun onDown(e: MotionEvent): Boolean {
        hadControls = playerView.isControllerFullyVisible
        return true
      }

      override fun onDoubleTap(e: MotionEvent): Boolean {
        val player = player ?: return false
        val direction = if (e.x < playerView.width / 3f) -1 else if (e.x > playerView.width * 2 / 3f) 1 else return false
        // With the controls in view the taps may be meant for one of them.
        if (hadControls || hasError || countdown != null) return false
        isSkipTap = true
        playerView.hideController()
        skip(player, direction, repeatCount = 0)
        return true
      }
    })
  }

  override fun dispatchTouchEvent(event: MotionEvent): Boolean {
    val player = player ?: return super.dispatchTouchEvent(event)
    if (hasError) {
      if (event.actionMasked == MotionEvent.ACTION_UP) tryAgain(player)
      return true
    }
    taps.onTouchEvent(event)
    if (isSkipTap) {
      // The player must not see any of the second tap: under the finger may be one of its buttons or its time bar.
      if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) isSkipTap = false
      return true
    }
    return super.dispatchTouchEvent(event)
  }

  private fun countDownToNext(player: ExoPlayer) {
    nextIndex = player.nextMediaItemIndex
    val next = queue.getOrNull(nextIndex) ?: return
    hideMessage()
    playerView.hideController()
    playerView.useController = false
    val title = app.movies.all.value[next.infoKey]?.displayTitle ?: next.title.name
    nextUp.show(if (next.isEpisode) "Next episode" else "Next video", title, onPlay = { playNext(player) }, onStop = ::leave)
    countdown = lifecycleScope.launch {
      for (seconds in NEXT_SECONDS downTo 1) {
        nextUp.count(seconds)
        delay(1_000)
      }
      playNext(player)
    }
  }

  private fun playNext(player: ExoPlayer) {
    // Only once, and to the one that was announced, wherever the player is by now.
    if (countdown == null) return
    cancelCountdown()
    player.seekToDefaultPosition(nextIndex)
    player.play()
  }

  private fun cancelCountdown() {
    val running = countdown ?: return
    countdown = null
    running.cancel()
    nextUp.isVisible = false
    playerView.useController = true
  }

  private fun skip(player: ExoPlayer, direction: Int, repeatCount: Int) {
    val duration = player.duration
    if (duration == C.TIME_UNSET || !player.isCurrentMediaItemSeekable) return
    // Holding the button covers a whole film without taking minutes.
    val step = if (repeatCount > 10) SEEK_MS * 3 else SEEK_MS
    val target = (player.currentPosition + direction * step).coerceIn(0, (duration - 1_000).coerceAtLeast(0))
    player.seekTo(target)
    showMessage("${formatTime(target)} / ${formatTime(duration)}", 1_200)
  }

  private fun showMessage(text: String, durationMs: Long?) {
    messageTimer?.cancel()
    messageView.text = text
    messageView.isVisible = true
    if (durationMs != null) messageTimer = lifecycleScope.launch {
      delay(durationMs)
      messageView.isVisible = false
    }
  }

  private fun hideMessage() {
    messageTimer?.cancel()
    messageView.isVisible = false
  }

  private fun buildViews() {
    fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()
    playerView = PlayerView(this).apply {
      keepScreenOn = true
      setShowSubtitleButton(true)
      setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
      controllerShowTimeoutMs = 4_000
      controllerAutoShow = false
      setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { titleView.visibility = it })
    }
    titleView = TextView(this).apply {
      setTextColor(Color.WHITE)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
      setShadowLayer(8f, 0f, 1f, Color.BLACK)
      visibility = View.GONE
    }
    messageView = TextView(this).apply {
      setTextColor(Color.WHITE)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
      gravity = Gravity.CENTER
      maxWidth = dp(560)
      setPadding(dp(20), dp(12), dp(20), dp(12))
      background = GradientDrawable().apply {
        setColor(0xE614181B.toInt())
        cornerRadius = dp(12).toFloat()
      }
      visibility = View.GONE
      accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    nextUp = NextUp(this)
    val root = FrameLayout(this).apply {
      setBackgroundColor(Color.BLACK)
      addView(playerView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
      addView(titleView, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(dp(48), dp(32), dp(48), 0) })
      addView(messageView, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(80) })
      addView(nextUp, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { setMargins(dp(48), 0, dp(48), dp(48)) })
    }
    setContentView(root)
  }

  companion object {
    private const val EXTRA_VIDEO = "video"
    private const val SEEK_MS = 10_000L
    private const val RESUME_MESSAGE_MS = 5_000L
    private const val NEXT_SECONDS = 10

    fun intent(context: Context, video: Video): Intent =
      // Two quick taps on "Play" must not open two players on top of each other.
      Intent(context, PlayerActivity::class.java).putExtra(EXTRA_VIDEO, video.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
  }
}
