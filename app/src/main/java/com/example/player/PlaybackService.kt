package com.example.player

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Media session service for Sonora playback.
 *
 * Fase 2A (this change): the service exists, is declared in the manifest with
 * the mediaPlayback foreground-service type, and compiles in isolation. The app
 * does not start or bind it yet, so playback behavior is unchanged: the
 * [YouTubePlayerEngine] in the ViewModel still owns the active player.
 *
 * Fase 2B (next batch): move player/engine ownership into this service, expose
 * the session to the UI through a MediaController, and let the service own the
 * queue and playback metadata. Only then do the notification, lock-screen
 * controls and background playback become real.
 *
 * Written from the public Media3 session pattern; no code copied from
 * aeri-mobile (GPL-3.0).
 */
class PlaybackService : MediaSessionService() {

  private var mediaSession: MediaSession? = null

  override fun onCreate() {
    super.onCreate()
    val player =
      ExoPlayer.Builder(this)
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build(),
          /* handleAudioFocus= */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()
    mediaSession = MediaSession.Builder(this, player).setId(SESSION_ID).build()
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
    mediaSession

  override fun onTaskRemoved(rootIntent: Intent?) {
    val player = mediaSession?.player
    if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
      stopSelf()
    }
    super.onTaskRemoved(rootIntent)
  }

  override fun onDestroy() {
    mediaSession?.run {
      player.release()
      release()
      mediaSession = null
    }
    super.onDestroy()
  }

  private companion object {
    const val SESSION_ID = "sonora-playback"
  }
}
