package com.example.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.data.cache.AudioCacheManager

/**
 * Same-process bridge between the UI and [PlaybackService] (Fase 2B).
 *
 * The service is the owner of the engine and the media session, which is
 * what makes background playback, the notification and lock-screen controls
 * real. The queue and track-loading logic still live in the ViewModel for
 * now, so the UI talks to the engine through this bridge instead of custom
 * session commands; external controllers (notification, lock screen,
 * Bluetooth, Android Auto) get standard transport + metadata through the
 * session, with next/previous delegated back to the ViewModel queue.
 *
 * A single [AudioCacheManager] and a single [YouTubePlayerEngine] exist per
 * process, whoever creates them first (UI or service), so cache records and
 * playback state can never split across two instances.
 *
 * Written from the public Media3 session pattern; no code copied from
 * aeri-mobile (GPL-3.0).
 */
object PlaybackBridge {
  @Volatile private var cacheManager: AudioCacheManager? = null
  @Volatile private var engineInstance: YouTubePlayerEngine? = null

  /** Queue navigation requested from outside the UI (notification, headset). */
  @Volatile var onSkipNext: (() -> Unit)? = null
  @Volatile var onSkipPrevious: (() -> Unit)? = null

  @Synchronized
  fun audioCacheManager(context: Context): AudioCacheManager =
    cacheManager ?: AudioCacheManager(context.applicationContext).also { cacheManager = it }

  @Synchronized
  fun engine(context: Context): YouTubePlayerEngine =
    engineInstance
      ?: YouTubePlayerEngine(context.applicationContext, audioCacheManager(context)).also {
        engineInstance = it
      }

  /** Starts the service so the session exists before/with playback. */
  fun startService(context: Context) {
    val intent = Intent(context, PlaybackService::class.java)
    // The service promotes itself to foreground via Media3 when playback
    // starts; starting it as a foreground service up front would require
    // calling startForeground within seconds even if nothing plays.
    // May be called from a notification next/previous while the app is in
    // background, where startService is restricted; the service is already
    // running then, so a failure here is harmless.
    runCatching { context.startService(intent) }
  }

  fun sessionToken(context: Context): androidx.media3.session.SessionToken =
    androidx.media3.session.SessionToken(
      context,
      ComponentName(context, PlaybackService::class.java),
    )

  @Synchronized
  internal fun releaseEngine() {
    engineInstance?.destroy()
    engineInstance = null
    onSkipNext = null
    onSkipPrevious = null
  }
}

/**
 * Player wrapper that advertises next/previous and delegates them to the
 * ViewModel queue, since the engine timeline holds a single item at a time.
 */
private class QueueForwardingPlayer(
  player: Player,
) : ForwardingPlayer(player) {

  override fun getAvailableCommands(): Player.Commands =
    super.getAvailableCommands()
      .buildUpon()
      .addAll(
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
      )
      .build()

  override fun isCommandAvailable(command: Int): Boolean =
    when (command) {
      Player.COMMAND_SEEK_TO_NEXT,
      Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
      Player.COMMAND_SEEK_TO_PREVIOUS,
      Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
      else -> super.isCommandAvailable(command)
    }

  override fun seekToNext() {
    PlaybackBridge.onSkipNext?.invoke() ?: super.seekToNext()
  }

  override fun seekToNextMediaItem() {
    PlaybackBridge.onSkipNext?.invoke() ?: super.seekToNextMediaItem()
  }

  override fun seekToPrevious() {
    PlaybackBridge.onSkipPrevious?.invoke() ?: super.seekToPrevious()
  }

  override fun seekToPreviousMediaItem() {
    PlaybackBridge.onSkipPrevious?.invoke() ?: super.seekToPreviousMediaItem()
  }
}

/**
 * Media session service for Sonora playback (Fase 2B).
 *
 * Owns the [YouTubePlayerEngine] (via [PlaybackBridge]) and publishes its
 * player as a [MediaSession]. Media3 promotes the service to foreground and
 * posts the media notification when playback starts, which is what keeps
 * music alive with the app in background or the screen off.
 */
class PlaybackService : MediaSessionService() {

  private var mediaSession: MediaSession? = null

  override fun onCreate() {
    super.onCreate()
    val engine = PlaybackBridge.engine(this)
    mediaSession =
      MediaSession.Builder(this, QueueForwardingPlayer(engine.player))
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
