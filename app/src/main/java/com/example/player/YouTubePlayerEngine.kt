package com.example.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.data.cache.AudioCacheManager
import com.example.data.downloads.DownloadSource
import com.example.data.model.AudioQuality
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Low-latency hybrid player engine:
 * 1) Plays directly from AudioCacheManager offline files (<30ms) when a track was auto-cached
 *    after 3+ plays.
 * 2) Otherwise races parallel stream extractors and plays via Media3 ExoPlayer + OkHttpDataSource
 *    with fast-start DefaultLoadControl (600ms initial buffer).
 * 3) Falls back to un-occluded m.youtube.com/watch DOM <video> bridge when video mode is enabled
 *    or direct extraction is unavailable.
 */
/**
 * Registrable engine callbacks (Fase 2B). The engine is owned by
 * [PlaybackService] through [PlaybackBridge]; the UI registers its callbacks
 * when it appears and clears them when it goes away, instead of the engine
 * being constructed by the ViewModel with fixed constructor lambdas.
 */
data class EngineCallbacks(
  val onReadyChanged: (Boolean) -> Unit = {},
  val onPlaybackStateChanged: (isPlaying: Boolean, isBuffering: Boolean) -> Unit = { _, _ -> },
  val onProgressChanged: (currentSeconds: Long, durationSeconds: Long) -> Unit = { _, _ -> },
  val onTrackEnded: () -> Unit = {},
  val onPlaybackConfirmed: (
    videoId: String,
    cacheableUrl: String?,
    headers: Map<String, String>,
    isHls: Boolean,
    isOfflineCacheHit: Boolean,
  ) -> Unit = { _, _, _, _, _ -> },
  val onPlaybackError: (message: String, isEmbedRestricted: Boolean) -> Unit = { _, _ -> },
  val onWebStageActiveChanged: (Boolean) -> Unit = {},
)

@OptIn(UnstableApi::class)
class YouTubePlayerEngine(
  context: Context,
  private val audioCacheManager: AudioCacheManager,
) {
  /** Set by the UI layer; defaults are no-ops so the service can run headless. */
  @Volatile var callbacks: EngineCallbacks = EngineCallbacks()

  private val onReadyChanged: (Boolean) -> Unit
    get() = callbacks.onReadyChanged
  private val onPlaybackStateChanged: (Boolean, Boolean) -> Unit
    get() = callbacks.onPlaybackStateChanged
  private val onProgressChanged: (Long, Long) -> Unit
    get() = callbacks.onProgressChanged
  private val onTrackEnded: () -> Unit
    get() = callbacks.onTrackEnded
  private val onPlaybackConfirmed: (String, String?, Map<String, String>, Boolean, Boolean) -> Unit
    get() = callbacks.onPlaybackConfirmed
  private val onPlaybackError: (String, Boolean) -> Unit
    get() = callbacks.onPlaybackError
  private val onWebStageActiveChanged: (Boolean) -> Unit
    get() = callbacks.onWebStageActiveChanged

  private val appContext = context.applicationContext
  private val mainHandler = Handler(Looper.getMainLooper())
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val streamExtractor = YouTubeStreamExtractor()
  private val streamProxyServer = LocalStreamProxyServer(streamExtractor, audioCacheManager)

  private val streamHttpClient: OkHttpClient =
    OkHttpClient.Builder()
      .addInterceptor(BrowserIdentityInterceptor(YouTubeStreamExtractor.STANDARD_BROWSER_USER_AGENT))
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()

  private val okHttpDataSourceFactory =
    OkHttpDataSource.Factory(streamHttpClient)
      .setUserAgent(YouTubeStreamExtractor.STANDARD_BROWSER_USER_AGENT)
      .setDefaultRequestProperties(BROWSER_DEFAULT_HEADERS)
  private val defaultDataSourceFactory = DefaultDataSource.Factory(appContext, okHttpDataSourceFactory)

  private val fastLoadControl =
    DefaultLoadControl.Builder()
      .setBufferDurationsMs(
        15_000, // minBufferMs
        30_000, // maxBufferMs
        600,    // bufferForPlaybackMs (fast start)
        1_200,  // bufferForPlaybackAfterRebufferMs
      )
      .build()

  private val exoPlayer: ExoPlayer =
    ExoPlayer.Builder(appContext)
      .setLoadControl(fastLoadControl)
      .setMediaSourceFactory(DefaultMediaSourceFactory(defaultDataSourceFactory))
      .setAudioAttributes(
        AudioAttributes.Builder()
          .setUsage(C.USAGE_MEDIA)
          .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
          .build(),
        true,
      )
      .setHandleAudioBecomingNoisy(true)
      .build()

  /**
   * The native player, exposed so [PlaybackService] can wrap it in a
   * MediaSession. Transport commands from the notification/lock screen act
   * on this player directly; the engine listener above keeps UI state in
   * sync through [callbacks].
   */
  val player: Player
    get() = exoPlayer

  /** Audio session the equalizer attaches to (native path only). */
  val audioSessionId: Int
    get() = exoPlayer.audioSessionId

  private var volumeRamp: Runnable? = null

  /**
   * Ramps native volume to [target] over [durationMs] with an equal-power
   * curve (crossfade). The WebView fallback has no volume we own, so it is
   * left untouched; callers only arm crossfade on the native path.
   */
  fun rampVolumeTo(target: Float, durationMs: Long) {
    volumeRamp?.let { mainHandler.removeCallbacks(it) }
    if (durationMs <= 0L) {
      exoPlayer.volume = target.coerceIn(0f, 1f)
      return
    }
    val startVolume = exoPlayer.volume
    val startAt = System.currentTimeMillis()
    val ramp =
      object : Runnable {
        override fun run() {
          val progress =
            ((System.currentTimeMillis() - startAt).toFloat() / durationMs).coerceIn(0f, 1f)
          val shaped =
            if (target < startVolume) CrossfadeMath.fadeOutGain(progress)
            else CrossfadeMath.fadeInGain(progress)
          exoPlayer.volume =
            (startVolume + (target - startVolume) * shaped).coerceIn(0f, 1f)
          if (progress < 1f) mainHandler.postDelayed(this, 50L)
        }
      }
    volumeRamp = ramp
    mainHandler.post(ramp)
  }

  /** Cancels any ramp and restores full volume (manual skip, pause, seek). */
  fun resetVolume() {
    volumeRamp?.let { mainHandler.removeCallbacks(it) }
    volumeRamp = null
    exoPlayer.volume = 1f
  }

  // ---- True-overlap crossfade (second player) ----
  //
  // The overlap player preloads the incoming track and plays it under the
  // outgoing one with equal-power ramps. It shares the main player's audio
  // session id so the system equalizer shapes both, and it never requests
  // audio focus (the main player owns it). The media session keeps pointing
  // at the main player: at promotion the queue reloads the incoming track
  // there at the overlap position, so notification/metadata/lyrics switch
  // once, at the end of the window, instead of mid-fade.
  private var overlapPlayer: ExoPlayer? = null
  private var overlapVideoId: String? = null
  @Volatile private var overlapReady = false
  private var overlapRampToken = 0

  private fun obtainOverlapPlayer(): ExoPlayer =
    overlapPlayer
      ?: ExoPlayer.Builder(appContext)
        .setLoadControl(fastLoadControl)
        .setMediaSourceFactory(DefaultMediaSourceFactory(defaultDataSourceFactory))
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build(),
          /* handleAudioFocus= */ false,
        )
        .setHandleAudioBecomingNoisy(false)
        .build()
        .also { player ->
          // Same session as the main player: one equalizer for both.
          runCatching { player.audioSessionId = exoPlayer.audioSessionId }
          player.volume = 0f
          player.addListener(
            object : Player.Listener {
              override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) overlapReady = true
              }
            }
          )
          overlapPlayer = player
        }

  /**
   * Preloads [videoId] on the overlap player (offline file first, then the
   * same proxy/direct resolution as normal playback). Returns false when
   * nothing playable resolved; the caller then falls back to the volume
   * ramp. Playback does not start until [startOverlap].
   */
  suspend fun prepareOverlap(
    videoId: String,
    quality: AudioQuality,
    title: String? = null,
    artist: String? = null,
    artworkUrl: String? = null,
  ): Boolean {
    if (overlapVideoId == videoId && overlapReady) return true
    val metadata =
      MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setArtworkUri(artworkUrl?.let { Uri.parse(it) })
        .build()
    val mediaItem: MediaItem =
      audioCacheManager.getOfflineFile(videoId)?.let { file ->
        MediaItem.Builder()
          .setUri(Uri.fromFile(file))
          .setMediaMetadata(metadata)
          .build()
      }
        ?: when (val resolved = streamProxyServer.resolvePlaybackTarget(videoId, quality)) {
          is ProxyResolutionResult.LocalFile ->
            MediaItem.Builder()
              .setUri(Uri.fromFile(resolved.file))
              .setMediaMetadata(metadata)
              .build()
          is ProxyResolutionResult.ProxyStream ->
            MediaItem.Builder()
              .setUri(resolved.proxyUrl)
              .setMediaMetadata(metadata)
              .build()
          is ProxyResolutionResult.DirectHls ->
            MediaItem.Builder()
              .setUri(resolved.hlsUrl)
              .setMimeType(MimeTypes.APPLICATION_M3U8)
              .setMediaMetadata(metadata)
              .build()
          ProxyResolutionResult.Unavailable -> return false
        }
    overlapVideoId = videoId
    overlapReady = false
    mainHandler.post {
      val player = obtainOverlapPlayer()
      player.stop()
      player.clearMediaItems()
      player.volume = 0f
      player.setMediaItem(mediaItem)
      player.playWhenReady = false
      player.prepare()
    }
    return true
  }

  fun isOverlapReady(videoId: String): Boolean =
    overlapVideoId == videoId && overlapReady

  /** Starts the preloaded overlap track at volume 0; ramp it up after. */
  fun startOverlap(videoId: String): Boolean {
    if (overlapVideoId != videoId) return false
    val player = overlapPlayer ?: return false
    mainHandler.post {
      player.volume = 0f
      player.playWhenReady = true
      player.play()
    }
    return true
  }

  fun rampOverlapVolumeTo(target: Float, durationMs: Long) {
    val player = overlapPlayer ?: return
    val token = ++overlapRampToken
    if (durationMs <= 0L) {
      player.volume = target.coerceIn(0f, 1f)
      return
    }
    val startVolume = player.volume
    val startAt = System.currentTimeMillis()
    val ramp =
      object : Runnable {
        override fun run() {
          if (token != overlapRampToken) return
          val progress =
            ((System.currentTimeMillis() - startAt).toFloat() / durationMs).coerceIn(0f, 1f)
          val shaped =
            if (target < startVolume) CrossfadeMath.fadeOutGain(progress)
            else CrossfadeMath.fadeInGain(progress)
          player.volume =
            (startVolume + (target - startVolume) * shaped).coerceIn(0f, 1f)
          if (progress < 1f) mainHandler.postDelayed(this, 50L)
        }
      }
    mainHandler.post(ramp)
  }

  fun overlapPositionSeconds(): Long =
    ((overlapPlayer?.currentPosition ?: 0L) / 1000L).coerceAtLeast(0L)

  /** Stops and clears the overlap player; safe to call any time. */
  fun stopOverlap() {
    overlapRampToken++
    overlapVideoId = null
    overlapReady = false
    val player = overlapPlayer ?: return
    mainHandler.post {
      player.pause()
      player.stop()
      player.clearMediaItems()
      player.volume = 0f
    }
  }

  private var activeVideoId: String? = null
  private var useWebVideoMode = false
  private var currentQuality = AudioQuality.HIGH
  private var loadJob: Job? = null
  private var prefetchJob: Job? = null

  private var activeModeIsNative = false
  private var pendingSeekSec: Long = 0L
  private var pendingWatchCandidates: List<ExtractedAudioStream> = emptyList()
  private var activeStreamForConfirm: ExtractedAudioStream? = null
  private var activeIsOfflineHit = false
  private var confirmedForCurrentLoad = false
  private var pendingMetadata: MediaMetadata? = null

  private val nativeProgressTicker =
    object : Runnable {
      override fun run() {
        if (activeModeIsNative) {
          val curSec = (exoPlayer.currentPosition / 1000L).coerceAtLeast(0L)
          val rawDur = exoPlayer.duration
          val durSec = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur / 1000L else 0L
          onProgressChanged(curSec, durSec)
          if (exoPlayer.isPlaying) {
            mainHandler.postDelayed(this, 500L)
          }
        }
      }
    }

  init {
    onReadyChanged(true)
    scope.launch(Dispatchers.IO) {
      streamProxyServer.start()
      streamExtractor.warmUp()
    }

    exoPlayer.addListener(
      object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
          if (!activeModeIsNative) return
          when (playbackState) {
            Player.STATE_BUFFERING -> onPlaybackStateChanged(false, true)
            Player.STATE_READY -> {
              val rawDur = exoPlayer.duration
              val durSec = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur / 1000L else 0L
              val curSec = (exoPlayer.currentPosition / 1000L).coerceAtLeast(0L)
              onProgressChanged(curSec, durSec)
              onPlaybackStateChanged(exoPlayer.isPlaying, false)
              // No confirmPlaybackOnce() here: STATE_READY also fires while
              // paused, and counting that as a play inflated the play count
              // and triggered caching for a track never actually heard.
              // Confirmation happens in onIsPlayingChanged(true).
              if (exoPlayer.isPlaying) startTicker()
            }
            Player.STATE_ENDED -> {
              stopTicker()
              onPlaybackStateChanged(false, false)
              onTrackEnded()
            }
            Player.STATE_IDLE -> Unit
          }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
          if (!activeModeIsNative) return
          val isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING
          onPlaybackStateChanged(isPlaying, isBuffering)
          if (isPlaying) {
            confirmPlaybackOnce()
            startTicker()
          } else {
            stopTicker()
          }
        }

        override fun onPlayerError(error: PlaybackException) {
          if (!activeModeIsNative) return
          val vid = activeVideoId ?: return
          Log.w(TAG, "ExoPlayer error (${error.errorCodeName}) for $vid", error)
          stopNativePlayer()
          if (useWebVideoMode) {
            onPlaybackStateChanged(false, false)
            onPlaybackError("No se pudo reproducir esta pista.", false)
          } else {
            val nextCandidate = pendingWatchCandidates.firstOrNull()
            if (nextCandidate != null) {
              pendingWatchCandidates = pendingWatchCandidates.drop(1)
              startNativeUriPlayback(vid, nextCandidate.url, nextCandidate, nextCandidate.isHls, pendingSeekSec)
            } else {
              startWatchWebPlayback(vid, pendingSeekSec)
            }
          }
        }
      }
    )
  }

  class PassThroughWebView(context: Context) : WebView(context) {
    var allowTouchInput: Boolean = false

    override fun onTouchEvent(event: MotionEvent?): Boolean =
      if (allowTouchInput) super.onTouchEvent(event) else false

    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean =
      if (allowTouchInput) super.onInterceptTouchEvent(ev) else false
  }

  private var webViewInstance: PassThroughWebView? = null

  @SuppressLint("SetJavaScriptEnabled")
  fun getOrCreateWebView(): PassThroughWebView {
    webViewInstance?.let { return it }
    val created =
      PassThroughWebView(appContext).apply {
        val wv = this
        setBackgroundColor(Color.BLACK)
        CookieManager.getInstance().apply {
          setAcceptCookie(true)
          setAcceptThirdPartyCookies(wv, true)
          setCookie("https://m.youtube.com", "CONSENT=YES+cb.20210328-17-p0.en+FX+678")
          setCookie("https://www.youtube.com", "CONSENT=YES+cb.20210328-17-p0.en+FX+678")
        }
        settings.apply {
          javaScriptEnabled = true
          domStorageEnabled = true
          mediaPlaybackRequiresUserGesture = false
          useWideViewPort = true
          loadWithOverviewMode = true
          userAgentString = MOBILE_CHROME_UA
          mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        webChromeClient =
          object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
              if (consoleMessage != null &&
                consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR
              ) {
                Log.w(TAG, "WebView JS Error: ${consoleMessage.message()}")
              }
              return super.onConsoleMessage(consoleMessage)
            }
          }
        webViewClient =
          object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
              view: WebView?,
              request: WebResourceRequest?,
            ): Boolean {
              val host = request?.url?.host.orEmpty()
              return !isAllowedWebHost(host)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
              super.onPageFinished(view, url)
              if (!activeModeIsNative && url?.contains("watch") == true) {
                injectWatchDomBridge(view)
              }
            }

            override fun onReceivedError(
              view: WebView?,
              request: WebResourceRequest?,
              error: WebResourceError?,
            ) {
              if (request?.isForMainFrame == true) {
                Log.w(TAG, "WebView load error: ${error?.description}")
                onPlaybackStateChanged(false, false)
                onPlaybackError("Sin conexión a internet para cargar esta pista.", false)
              }
            }
          }
        addJavascriptInterface(PlayerBridge(), "SonoraBridge")
      }
    webViewInstance = created
    return created
  }

  /**
   * Resolves a direct downloadable source for explicit offline downloads,
   * reusing the same extractor race as playback. HLS-only results return
   * null: an .m3u8 playlist is not an offline file, and segment stitching
   * is out of scope for this batch.
   */
  suspend fun resolveDownloadSource(
    videoId: String,
    quality: AudioQuality = currentQuality,
  ): DownloadSource? {
    val streams = streamExtractor.extractAudioStreams(videoId, quality)
    val direct = streams.firstOrNull { !it.isHls && !it.cacheableDirectUrl.isNullOrBlank() }
      ?: return null
    return DownloadSource(url = direct.cacheableDirectUrl!!, headers = direct.headers)
  }

  fun prefetchNextTrack(videoId: String?, quality: AudioQuality = currentQuality) {
    if (videoId.isNullOrBlank()) return
    if (audioCacheManager.getOfflineFile(videoId) != null) return
    prefetchJob?.cancel()
    prefetchJob = scope.launch { streamExtractor.prefetch(videoId, quality) }
  }

  fun loadTrack(
    videoId: String,
    videoMode: Boolean,
    quality: AudioQuality = currentQuality,
    startAtSeconds: Long = 0L,
    title: String? = null,
    artist: String? = null,
    artworkUrl: String? = null,
  ) {
    if (title != null || artist != null || artworkUrl != null) {
      pendingMetadata =
        MediaMetadata.Builder()
          .setTitle(title)
          .setArtist(artist)
          .setArtworkUri(artworkUrl?.let { Uri.parse(it) })
          .build()
    }
    activeVideoId = videoId
    useWebVideoMode = videoMode
    currentQuality = quality
    pendingSeekSec = startAtSeconds
    confirmedForCurrentLoad = false
    activeStreamForConfirm = null
    activeIsOfflineHit = false
    loadJob?.cancel()

    stopNativePlayer()
    pauseWebPlayer()

    // Instant offline playback path for tracks auto-cached after multiple plays
    if (!videoMode) {
      val cachedFile = audioCacheManager.getOfflineFile(videoId)
      if (cachedFile != null) {
        startOfflineFilePlayback(videoId, cachedFile, startAtSeconds)
        return
      }
    }

    if (videoMode) {
      startWatchWebPlayback(videoId, startAtSeconds)
    } else {
      onPlaybackStateChanged(false, true)
      loadJob =
        scope.launch {
          when (val resolved = streamProxyServer.resolvePlaybackTarget(videoId, quality)) {
            is ProxyResolutionResult.LocalFile -> {
              if (activeVideoId != videoId || useWebVideoMode) return@launch
              startOfflineFilePlayback(videoId, resolved.file, startAtSeconds)
            }
            is ProxyResolutionResult.ProxyStream -> {
              if (activeVideoId != videoId || useWebVideoMode) return@launch
              pendingWatchCandidates = listOf(resolved.primaryStream)
              startNativeUriPlayback(
                videoId = videoId,
                playbackUri = resolved.proxyUrl,
                confirmStream = resolved.primaryStream,
                isHls = false,
                startAtSeconds = startAtSeconds,
              )
            }
            is ProxyResolutionResult.DirectHls -> {
              if (activeVideoId != videoId || useWebVideoMode) return@launch
              pendingWatchCandidates = emptyList()
              startNativeUriPlayback(
                videoId = videoId,
                playbackUri = resolved.hlsUrl,
                confirmStream = resolved.primaryStream,
                isHls = true,
                startAtSeconds = startAtSeconds,
              )
            }
            ProxyResolutionResult.Unavailable -> {
              if (activeVideoId != videoId || useWebVideoMode) return@launch
              Log.i(TAG, "Proxy resolver yielded none for $videoId; starting Watch DOM fallback")
              startWatchWebPlayback(videoId, startAtSeconds)
            }
          }
        }
    }
  }

  fun setVideoMode(
    videoMode: Boolean,
    currentPositionSec: Long,
    quality: AudioQuality = currentQuality,
  ) {
    val vid = activeVideoId ?: return
    if (useWebVideoMode == videoMode) return
    loadTrack(vid, videoMode = videoMode, quality = quality, startAtSeconds = currentPositionSec)
  }

  fun updateQuality(quality: AudioQuality, currentPositionSec: Long) {
    currentQuality = quality
    val vid = activeVideoId ?: return
    if (!useWebVideoMode && !activeIsOfflineHit) {
      loadTrack(vid, videoMode = false, quality = quality, startAtSeconds = currentPositionSec)
    }
  }

  fun play() {
    if (activeModeIsNative) {
      exoPlayer.playWhenReady = true
      exoPlayer.play()
      startTicker()
    } else {
      evalJs("if (window.sonoraPlay) window.sonoraPlay();")
    }
  }

  fun pause() {
    if (activeModeIsNative) {
      exoPlayer.pause()
      stopTicker()
      onPlaybackStateChanged(false, false)
    } else {
      evalJs("if (window.sonoraPause) window.sonoraPause();")
      // Report paused immediately, like the native path: the UI no longer
      // paints pause optimistically, and a dead JS bridge must not leave
      // it stuck showing "playing".
      onPlaybackStateChanged(false, false)
    }
  }

  fun seekTo(seconds: Long) {
    if (activeModeIsNative) {
      pendingSeekSec = seconds
      exoPlayer.seekTo(seconds * 1000L)
      val rawDur = exoPlayer.duration
      val durSec = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur / 1000L else 0L
      onProgressChanged(seconds, durSec)
    } else {
      evalJs("if (window.sonoraSeek) window.sonoraSeek($seconds);")
    }
  }

  fun destroy() {
    stopOverlap()
    overlapPlayer?.release()
    overlapPlayer = null
    volumeRamp?.let { mainHandler.removeCallbacks(it) }
    loadJob?.cancel()
    prefetchJob?.cancel()
    scope.cancel()
    streamProxyServer.stop()
    stopNativePlayer()
    exoPlayer.release()
    webViewInstance?.let { wv ->
      wv.evaluateJavascript("if (window.sonoraStop) window.sonoraStop();", null)
      wv.removeJavascriptInterface("SonoraBridge")
      wv.stopLoading()
      wv.destroy()
      webViewInstance = null
    }
    onWebStageActiveChanged(false)
  }

  private fun startOfflineFilePlayback(
    videoId: String,
    file: File,
    startAtSeconds: Long,
  ) {
    activeModeIsNative = true
    activeIsOfflineHit = true
    pendingSeekSec = startAtSeconds
    onWebStageActiveChanged(false)
    onPlaybackStateChanged(false, true)
    Log.i(TAG, "Playing offline cached audio for $videoId (${file.length()} bytes)")

    mainHandler.post {
      if (activeVideoId != videoId || !activeModeIsNative) return@post
      val mediaItem =
        MediaItem.Builder()
          .setUri(Uri.fromFile(file))
          .setMediaMetadata(pendingMetadata ?: MediaMetadata.EMPTY)
          .build()
      exoPlayer.setMediaItem(mediaItem)
      if (startAtSeconds > 0L) {
        exoPlayer.seekTo(startAtSeconds * 1000L)
      }
      exoPlayer.playWhenReady = true
      exoPlayer.prepare()
    }
  }

  private fun startNativeUriPlayback(
    videoId: String,
    playbackUri: String,
    confirmStream: ExtractedAudioStream,
    isHls: Boolean,
    startAtSeconds: Long,
  ) {
    activeModeIsNative = true
    activeIsOfflineHit = false
    activeStreamForConfirm = confirmStream
    pendingSeekSec = startAtSeconds
    onWebStageActiveChanged(false)
    onPlaybackStateChanged(false, true)
    Log.i(TAG, "Starting ExoPlayer via ${confirmStream.sourceLabel} for $videoId")

    mainHandler.post {
      if (activeVideoId != videoId || !activeModeIsNative) return@post
      // Keep ExoPlayer User-Agent & headers strictly indistinguishable from a standard browser
      okHttpDataSourceFactory.setUserAgent(YouTubeStreamExtractor.STANDARD_BROWSER_USER_AGENT)
      okHttpDataSourceFactory.setDefaultRequestProperties(BROWSER_DEFAULT_HEADERS)

      val mediaItemBuilder =
        MediaItem.Builder()
          .setUri(playbackUri)
          .setMediaMetadata(pendingMetadata ?: MediaMetadata.EMPTY)
      if (isHls) {
        mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
      }
      exoPlayer.setMediaItem(mediaItemBuilder.build())
      if (startAtSeconds > 0L) {
        exoPlayer.seekTo(startAtSeconds * 1000L)
      }
      exoPlayer.playWhenReady = true
      exoPlayer.prepare()
    }
  }

  private fun confirmPlaybackOnce() {
    if (confirmedForCurrentLoad) return
    val vid = activeVideoId ?: return
    confirmedForCurrentLoad = true
    val stream = activeStreamForConfirm
    onPlaybackConfirmed(
      vid,
      stream?.cacheableDirectUrl,
      stream?.headers ?: emptyMap(),
      stream?.isHls == true && stream.cacheableDirectUrl == null,
      activeIsOfflineHit,
    )
  }

  private fun startWatchWebPlayback(videoId: String, startAtSeconds: Long) {
    activeModeIsNative = false
    pendingSeekSec = startAtSeconds
    onWebStageActiveChanged(true)
    onPlaybackStateChanged(false, true)
    mainHandler.post {
      runCatching {
          val wv = getOrCreateWebView()
          wv.onResume()
          wv.resumeTimers()
          val tParam = if (startAtSeconds > 0L) "&t=${startAtSeconds}s" else ""
          wv.loadUrl("https://m.youtube.com/watch?v=$videoId&hl=es$tParam")
        }
        .onFailure { err ->
          Log.e(TAG, "WebView fallback unavailable", err)
          onWebStageActiveChanged(false)
          onPlaybackStateChanged(false, false)
          onPlaybackError("No se pudo iniciar el reproductor web en este dispositivo.", false)
        }
    }
  }

  private fun injectWatchDomBridge(view: WebView?) {
    val startSeek = pendingSeekSec
    val js =
      """
      (function() {
        var styleId = '__sonora_style';
        if (!document.getElementById(styleId)) {
          var style = document.createElement('style');
          style.id = styleId;
          style.textContent = 'ytm-mobile-topbar-renderer, ytm-pivot-bar-renderer, .watch-below-the-player { opacity: 0.01 !important; pointer-events: none !important; } body, ytm-app { background: #0E0D13 !important; }';
          (document.head || document.documentElement).appendChild(style);
        }

        if (window.__sonoraTimer) clearInterval(window.__sonoraTimer);
        var seekApplied = false;
        var lastEndedId = '';

        function attachToVideo() {
          var v = document.querySelector('video');
          if (!v) return;
          if (!v.__sonoraBound) {
            v.__sonoraBound = true;
            v.addEventListener('play', function() {
              if (!document.querySelector('.ad-showing')) {
                SonoraBridge.onStateChange(1);
              }
            });
            v.addEventListener('pause', function() {
              if (!document.querySelector('.ad-showing')) {
                SonoraBridge.onStateChange(2);
              }
            });
            v.addEventListener('waiting', function() {
              SonoraBridge.onStateChange(3);
            });
            v.addEventListener('ended', function() {
              if (!document.querySelector('.ad-showing') && lastEndedId !== location.href) {
                lastEndedId = location.href;
                SonoraBridge.onStateChange(0);
              }
            });
          }

          var adShowing = document.querySelector('.ad-showing');
          if (adShowing) {
            v.muted = true;
            v.playbackRate = 16;
            var skipBtn = document.querySelector('.ytp-skip-ad-button, .ytp-ad-skip-button');
            if (skipBtn) skipBtn.click();
          } else {
            var unmuteBtn = document.querySelector('.ytm-mute-button, [aria-label*="Unmute"], [aria-label*="Desactivar silencio"]');
            if (unmuteBtn && v.muted) unmuteBtn.click();
            if (v.muted) v.muted = false;
            if (v.playbackRate !== 1) v.playbackRate = 1;
            if (!seekApplied && $startSeek > 0 && v.duration > $startSeek) {
              v.currentTime = $startSeek;
              seekApplied = true;
            }
            if (v.paused && v.readyState >= 2) {
              v.play().catch(function(){});
            }
            SonoraBridge.onProgress(v.currentTime || 0, v.duration || 0);
            if (!v.paused) {
              SonoraBridge.onStateChange(1);
            }
          }
        }

        window.sonoraPlay = function() {
          var v = document.querySelector('video');
          if (v) { v.muted = false; v.play().catch(function(){}); }
        };
        window.sonoraPause = function() {
          var v = document.querySelector('video');
          if (v) v.pause();
        };
        window.sonoraSeek = function(sec) {
          var v = document.querySelector('video');
          if (v) v.currentTime = sec;
        };
        window.sonoraStop = function() {
          var v = document.querySelector('video');
          if (v) v.pause();
        };

        window.__sonoraTimer = setInterval(attachToVideo, 500);
        attachToVideo();
      })();
      """
        .trimIndent()
    view?.evaluateJavascript(js, null)
  }

  private fun stopNativePlayer() {
    stopTicker()
    activeModeIsNative = false
    mainHandler.post {
      exoPlayer.stop()
      exoPlayer.clearMediaItems()
    }
  }

  private fun pauseWebPlayer() {
    onWebStageActiveChanged(false)
    val wv = webViewInstance ?: return
    mainHandler.post {
      wv.evaluateJavascript("if (window.sonoraPause) window.sonoraPause();", null)
    }
  }

  private fun startTicker() {
    mainHandler.removeCallbacks(nativeProgressTicker)
    mainHandler.post(nativeProgressTicker)
  }

  private fun stopTicker() {
    mainHandler.removeCallbacks(nativeProgressTicker)
  }

  private fun evalJs(script: String) {
    val wv = webViewInstance ?: return
    mainHandler.post { wv.evaluateJavascript(script, null) }
  }

  private inner class PlayerBridge {
    @JavascriptInterface
    fun onStateChange(state: Int) {
      mainHandler.post {
        if (activeModeIsNative) return@post
        when (state) {
          1 -> {
            confirmPlaybackOnce()
            onPlaybackStateChanged(true, false) // PLAYING
          }
          2 -> onPlaybackStateChanged(false, false) // PAUSED
          3 -> onPlaybackStateChanged(false, true) // BUFFERING
          0 -> {
            onPlaybackStateChanged(false, false)
            onTrackEnded()
          }
          else -> Unit
        }
      }
    }

    @JavascriptInterface
    fun onProgress(currentSec: Double, durationSec: Double) {
      mainHandler.post {
        if (activeModeIsNative) return@post
        val current = currentSec.toLong().coerceAtLeast(0L)
        val duration = durationSec.toLong().coerceAtLeast(0L)
        onProgressChanged(current, duration)
      }
    }
  }

  companion object {
    private const val TAG = "YouTubePlayerEngine"

    private val ALLOWED_WEB_HOSTS =
      listOf("youtube.com", "youtu.be", "googlevideo.com", "ytimg.com", "accounts.google.com")

    /**
     * Exact host or true subdomain only. A plain endsWith("youtube.com") would also
     * accept look-alike domains such as fakeyoutube.com, which must never receive
     * the JavaScript bridge.
     */
    internal fun isAllowedWebHost(host: String): Boolean {
      val normalized = host.lowercase().trimEnd('.')
      return ALLOWED_WEB_HOSTS.any { domain ->
        normalized == domain || normalized.endsWith(".$domain")
      }
    }
    private const val MOBILE_CHROME_UA =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

    private val BROWSER_DEFAULT_HEADERS =
      mapOf(
        "User-Agent" to YouTubeStreamExtractor.STANDARD_BROWSER_USER_AGENT,
        "Accept" to "*/*",
        "Accept-Language" to "es-ES,es;q=0.9,en;q=0.8",
        "Sec-Ch-Ua" to "\"Chromium\";v=\"134\", \"Google Chrome\";v=\"134\", \"Not:A-Brand\";v=\"24\"",
        "Sec-Ch-Ua-Mobile" to "?0",
        "Sec-Ch-Ua-Platform" to "\"Windows\"",
      )
  }
}
