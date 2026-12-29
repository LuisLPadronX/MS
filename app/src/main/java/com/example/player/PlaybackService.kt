package com.example.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.data.cache.AudioCacheManager
import com.example.data.downloads.DownloadManager
import com.example.data.history.HistoryRepository
import com.example.ui.RepeatMode

/**
 * Same-process bridge between the UI and [PlaybackService] (Fase 2B).
 *
 * The service is the owner of the engine, the queue and the media session,
 * which is what makes background playback, the notification and lock-screen
 * controls real. Since Fase 2C the queue and track-loading logic live in
 * [QueueController] on this side of the bridge: the UI sends commands and
 * observes state, and external controllers (notification, lock screen,
 * Bluetooth, Android Auto) get standard transport + metadata through the
 * session, with next/previous, shuffle and repeat acting on the queue
 * directly — no ViewModel needs to be alive for the queue to advance.
 *
 * A single [AudioCacheManager], [YouTubePlayerEngine] and [QueueController]
 * exist per process, whoever creates them first (UI or service), so cache
 * records and playback state can never split across two instances.
 *
 * Written from the public Media3 session pattern; no code copied from
 * aeri-mobile (GPL-3.0).
 */
object PlaybackBridge {
  @Volatile private var cacheManager: AudioCacheManager? = null
  @Volatile private var engineInstance: YouTubePlayerEngine? = null
  @Volatile private var queueControllerInstance: QueueController? = null
  @Volatile private var equalizerInstance: EqualizerController? = null
  @Volatile private var downloadManagerInstance: DownloadManager? = null
  @Volatile private var historyRepositoryInstance: HistoryRepository? = null

  @Synchronized
  fun audioCacheManager(context: Context): AudioCacheManager =
    cacheManager ?: AudioCacheManager(context.applicationContext).also { cacheManager = it }

  @Synchronized
  fun engine(context: Context): YouTubePlayerEngine =
    engineInstance
      ?: YouTubePlayerEngine(context.applicationContext, audioCacheManager(context)).also {
        engineInstance = it
      }

  /**
   * The queue owner. Creating it installs the engine callbacks, so playback
   * state, auto-advance and restricted-track skipping work headless even if
   * the service starts before any UI.
   */
  @Synchronized
  fun queueController(context: Context): QueueController =
    queueControllerInstance
      ?: QueueController(
          context.applicationContext,
          engine(context),
          audioCacheManager(context),
          historyRepository(context),
        )
        .also { queueControllerInstance = it }

  /**
   * Equalizer attached to the engine audio session, created on first use.
   * Settings are applied by the UI layer; the effect itself lives here so
   * it survives UI death together with the player it shapes.
   */
  @Synchronized
  fun equalizer(context: Context): EqualizerController =
    equalizerInstance
      ?: EqualizerController(engine(context).audioSessionId).also {
        equalizerInstance = it
      }

  /**
   * Explicit offline downloads, process-wide like the engine so they keep
   * running when the UI dies. Source resolution reuses the engine extractor.
   */
  @Synchronized
  fun downloadManager(context: Context): DownloadManager =
    downloadManagerInstance
      ?: DownloadManager(
          context.applicationContext,
          resolveSource = { track, quality ->
            engine(context).resolveDownloadSource(track.videoId, quality)
          },
        )
        .also { downloadManagerInstance = it }

  /**
   * Local play history, process-wide: the queue records confirmed plays
   * through it service-side and the UI observes the same instance, so
   * Recientes/Más escuchadas stay live and recording survives UI death.
   * Deliberately not dropped in [releaseEngine]: the next queue must keep
   * writing to the same state the UI may still be observing.
   */
  @Synchronized
  fun historyRepository(context: Context): HistoryRepository =
    historyRepositoryInstance
      ?: HistoryRepository(context.applicationContext).also {
        historyRepositoryInstance = it
      }

  /** Starts the service so the session exists before/with playback. */
  fun startService(context: Context) {
    val intent = Intent(context, PlaybackService::class.java)
    // The service promotes itself to foreground via Media3 when playback
    // starts; starting it as a foreground service up front would require
    // calling startForeground within seconds even if nothing plays.
    // May be called while the app is in background, where startService is
    // restricted; the service is already running then, so a failure here
    // is harmless.
    runCatching { context.startService(intent) }
  }

  fun sessionToken(context: Context): androidx.media3.session.SessionToken =
    androidx.media3.session.SessionToken(
      context,
      ComponentName(context, PlaybackService::class.java),
    )

  @Synchronized
  internal fun releaseEngine() {
    queueControllerInstance?.onMessage = null
    queueControllerInstance = null
    equalizerInstance?.release()
    equalizerInstance = null
    engineInstance?.destroy()
    engineInstance = null
  }
}

/**
 * Player wrapper that advertises next/previous, shuffle and repeat and
 * delegates them to the [QueueController], since the engine timeline holds
 * a single item at a time. This is what keeps the queue advancing from the
 * notification, lock screen or headset after the UI is gone, and what lets
 * external controllers toggle shuffle/repeat in sync with the app.
 */
private class QueueForwardingPlayer(
  player: Player,
  private val queue: QueueController,
) : ForwardingPlayer(player) {

  override fun getAvailableCommands(): Player.Commands =
    super.getAvailableCommands()
      .buildUpon()
      .addAll(
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_SET_SHUFFLE_MODE,
        Player.COMMAND_SET_REPEAT_MODE,
      )
      .build()

  override fun isCommandAvailable(command: Int): Boolean =
    when (command) {
      Player.COMMAND_SEEK_TO_NEXT,
      Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
      Player.COMMAND_SEEK_TO_PREVIOUS,
      Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
      Player.COMMAND_SET_SHUFFLE_MODE,
      Player.COMMAND_SET_REPEAT_MODE -> true
      else -> super.isCommandAvailable(command)
    }

  override fun seekToNext() = queue.skipNext()

  override fun seekToNextMediaItem() = queue.skipNext()

  override fun seekToPrevious() = queue.skipPrevious()

  override fun seekToPreviousMediaItem() = queue.skipPrevious()

  override fun getShuffleModeEnabled(): Boolean = queue.state.value.shuffleEnabled

  override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
    queue.setShuffleEnabled(shuffleModeEnabled)
  }

  override fun getRepeatMode(): Int =
    when (queue.state.value.repeatMode) {
      RepeatMode.OFF -> Player.REPEAT_MODE_OFF
      RepeatMode.ALL -> Player.REPEAT_MODE_ALL
      RepeatMode.ONE -> Player.REPEAT_MODE_ONE
    }

  override fun setRepeatMode(repeatMode: Int) {
    queue.setRepeatMode(
      when (repeatMode) {
        Player.REPEAT_MODE_ALL -> RepeatMode.ALL
        Player.REPEAT_MODE_ONE -> RepeatMode.ONE
        else -> RepeatMode.OFF
      }
    )
  }
}

/**
 * Media session service for Sonora playback (Fase 2B).
 *
 * Owns the [YouTubePlayerEngine] and [QueueController] (via
 * [PlaybackBridge]) and publishes the player as a [MediaSession]. Media3
 * promotes the service to foreground and posts the media notification when
 * playback starts, which is what keeps music alive with the app in
 * background or the screen off — queue included, since Fase 2C.
 */
class PlaybackService : MediaSessionService() {

  private var mediaSession: MediaSession? = null

  override fun onCreate() {
    super.onCreate()
    val engine = PlaybackBridge.engine(this)
    val queue = PlaybackBridge.queueController(this)
    mediaSession =
      MediaSession.Builder(this, QueueForwardingPlayer(engine.player, queue))
        .setId(SESSION_ID)
        .build()
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
    mediaSession

  override fun onTaskRemoved(rootIntent: Intent?) {
    val player = mediaSession?.player
    if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
      stopSelf()
    }
    // If music is playing, keep the service (and notification) alive after
    // the task is swiped away; that is the point of background playback.
    super.onTaskRemoved(rootIntent)
  }

  override fun onDestroy() {
    mediaSession?.run {
      release()
      mediaSession = null
    }
    PlaybackBridge.releaseEngine()
    super.onDestroy()
  }

  private companion object {
    const val SESSION_ID = "sonora-playback"
  }
}
