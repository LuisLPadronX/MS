package com.example.player

import android.content.Context
import com.example.data.cache.AudioCacheManager
import com.example.data.history.HistoryRepository
import com.example.data.model.AudioQuality
import com.example.data.model.MusicTrack
import com.example.ui.RepeatMode
import com.example.ui.canAdvanceQueue
import com.example.ui.dedupeQueueByVideoId
import com.example.ui.nextShuffleIndex
import com.example.ui.previousSequentialIndex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Playback + queue state owned by the service side (Fase 2C). The UI merges
 * this into its own state (expanded/video-mode flags stay UI-local); external
 * controllers read transport-relevant parts through the media session.
 */
data class QueuePlaybackState(
  val currentTrack: MusicTrack? = null,
  val queue: List<MusicTrack> = emptyList(),
  val currentIndex: Int = -1,
  val isPlaying: Boolean = false,
  val isBuffering: Boolean = false,
  val isEngineReady: Boolean = false,
  val isOfflineCachePlayback: Boolean = false,
  val positionSeconds: Long = 0L,
  val durationSeconds: Long = 0L,
  val shuffleEnabled: Boolean = false,
  val repeatMode: RepeatMode = RepeatMode.OFF,
  val isWebStageActive: Boolean = false,
  val playerError: String? = null,
)

/**
 * Owner of the queue, shuffle/repeat and track loading (Fase 2C).
 *
 * Until Fase 2B the queue lived in the ViewModel and the session delegated
 * next/previous back to it: if the UI died, the queue died with it even
 * though the service kept playing. Now the queue lives here, next to the
 * engine, created by [PlaybackBridge] whoever asks first (UI or service).
 * The ViewModel only sends commands and observes [state]; notification,
 * lock-screen and headset next/previous, shuffle and repeat act on this
 * controller directly through the session, with no UI alive.
 *
 * Fase 4 behaviour is preserved verbatim: dedupe by videoId, shuffle
 * history, no speculative prefetch, play confirmation only once audio is
 * actually sounding. The WebView fallback stays an engine/UI concern: this
 * controller only forwards the video-mode flag on load.
 *
 * Written from the public Media3 session pattern; no code copied from
 * aeri-mobile (GPL-3.0).
 */
class QueueController(
  private val appContext: Context,
  private val engine: YouTubePlayerEngine,
  private val audioCacheManager: AudioCacheManager,
  private val historyRepository: HistoryRepository = HistoryRepository(appContext),
) {

  private val _state = MutableStateFlow(QueuePlaybackState())
  val state: StateFlow<QueuePlaybackState> = _state.asStateFlow()

  /** User-facing notices (queue adds, restricted-track skip). UI-registered. */
  @Volatile var onMessage: ((String) -> Unit)? = null

  /** Stream quality for the next load; the UI keeps it in sync with settings. */
  @Volatile var quality: AudioQuality = AudioQuality.HIGH

  /** Video/WebView mode is chosen in the UI but applied on every load here. */
  @Volatile var videoMode: Boolean = false
    private set

  /**
   * Indices played before the current one within the same queue, most recent
   * last. Lets skipPrevious in shuffle return to the track that actually
   * played before instead of the sequential neighbour. Cleared whenever the
   * queue identity changes (new queue, removal, related expansion).
   */
  private val shuffleHistory = ArrayDeque<Int>()

  private var consecutiveRestrictedErrors = 0

  /**
   * History counts once per queue start: quality/video-mode changes reload
   * the same track in the engine and re-fire confirmation, and that must
   * not inflate the count. Reset only by [startPlaybackAt].
   */
  private var historyRecordedForCurrentStart = false

  /** Natural-end crossfade length in seconds; 0 = off. Synced from settings. */
  @Volatile var crossfadeSeconds: Int = 0

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var crossfadeJob: Job? = null
  private var crossfadeArmedForVideoId: String? = null
  private var crossfadeAdvancing = false

  // True-overlap state: the incoming index is chosen at prepare time (in
  // shuffle it must be fixed before preloading), and promotion reloads it
  // on the session player at the overlap position.
  private var overlapPrepareJob: Job? = null
  private var overlapPreparedForVideoId: String? = null
  private var overlapNextIndex: Int? = null
  private var overlapActive = false


  init {
    engine.callbacks =
      EngineCallbacks(
        onReadyChanged = { ready -> _state.update { it.copy(isEngineReady = ready) } },
        onPlaybackStateChanged = { playing, buffering ->
          if (playing) consecutiveRestrictedErrors = 0
          _state.update { it.copy(isPlaying = playing, isBuffering = buffering) }
        },
        onProgressChanged = { current, duration ->
          _state.update { state ->
            val effectiveDuration =
              if (duration > 0L) duration else state.currentTrack?.durationSeconds ?: 0L
            state.copy(positionSeconds = current, durationSeconds = effectiveDuration)
          }
          maybeArmCrossfade(current, duration)
        },
        onTrackEnded = { handleTrackEnded() },
        onPlaybackConfirmed = { videoId, cacheableUrl, headers, isHls, isOfflineHit ->
          _state.update { it.copy(isOfflineCachePlayback = isOfflineHit) }
          val track =
            _state.value.currentTrack?.takeIf { it.videoId == videoId }
              ?: _state.value.queue.firstOrNull { it.videoId == videoId }
          if (track != null) {
            // History records here, on engine confirmation (audio actually
            // sounding, once per load), never on tap or on a failed load.
            // This controller lives service-side, so plays keep recording
            // with no UI alive; the repository no-ops while paused.
            if (!historyRecordedForCurrentStart) {
              historyRecordedForCurrentStart = true
              historyRepository.recordConfirmedPlay(track)
            }
            audioCacheManager.recordPlaybackAndCacheIfEligible(
              track = track,
              streamUrl = cacheableUrl,
              headers = headers,
              isHls = isHls,
            )
          }
          // Prefetch the next track in queue so skipNext is instantaneous.
          // Skipped in shuffle: the next track is not known yet, so resolving
          // the sequential neighbour would spend data on a guess.
          val state = _state.value
          val nextTrack =
            if (state.shuffleEnabled) null else state.queue.getOrNull(state.currentIndex + 1)
          if (nextTrack != null) {
            engine.prefetchNextTrack(nextTrack.videoId, quality)
          }
        },
        onPlaybackError = { msg, isEmbedRestricted ->
          val state = _state.value
          val canAutoAdvance =
            isEmbedRestricted &&
              consecutiveRestrictedErrors < 2 &&
              canAdvanceQueue(
                queueSize = state.queue.size,
                currentIndex = state.currentIndex,
                shuffleEnabled = state.shuffleEnabled,
                repeatAll = state.repeatMode == RepeatMode.ALL,
              )
          if (canAutoAdvance) {
            consecutiveRestrictedErrors++
            onMessage?.invoke("Pista no disponible; pasando a la siguiente…")
            skipNext()
          } else {
            _state.update {
              it.copy(isPlaying = false, isBuffering = false, playerError = msg)
            }
          }
        },
        onWebStageActiveChanged = { active ->
          _state.update { it.copy(isWebStageActive = active) }
        },
      )
  }

  /**
   * Starts [track] with [queueTracks] as its queue. Returns true when the
   * queue ended up as a single online track, so the caller (UI, which owns
   * the repository) may fetch related tracks and hand them to
   * [expandWithRelated]. The queue itself never waits on that fetch.
   */
  fun playTrack(track: MusicTrack, queueTracks: List<MusicTrack> = emptyList()): Boolean {
    cancelCrossfade()
    consecutiveRestrictedErrors = 0
    shuffleHistory.clear()
    // Dedupe by videoId: with duplicates every lookup resolves to the first
    // index, so tapping the second copy would play (and highlight) the first.
    val effectiveQueue =
      dedupeQueueByVideoId(
        when {
          queueTracks.isNotEmpty() -> {
            if (queueTracks.any { it.videoId == track.videoId }) queueTracks
            else listOf(track) + queueTracks
          }
          else -> listOf(track)
        }
      )
    val idx = effectiveQueue.indexOfFirst { it.videoId == track.videoId }.coerceAtLeast(0)
    startPlaybackAt(effectiveQueue, idx)
    return effectiveQueue.size == 1 &&
      audioCacheManager.getOfflineFile(track.videoId) == null
  }

  /** Appends related tracks if [track] is still current with a lone queue. */
  fun expandWithRelated(track: MusicTrack, related: List<MusicTrack>) {
    if (related.isEmpty()) return
    _state.update { state ->
      if (state.currentTrack?.videoId == track.videoId && state.queue.size <= 1) {
        shuffleHistory.clear()
        state.copy(
          queue = dedupeQueueByVideoId(listOf(track) + related),
          currentIndex = 0,
        )
      } else {
        state
      }
    }
  }

  fun playQueueIndex(index: Int) {
    cancelCrossfade()
    consecutiveRestrictedErrors = 0
    val state = _state.value
    val q = state.queue
    if (index in q.indices) {
      if (index != state.currentIndex) pushShuffleHistory(state.currentIndex)
      startPlaybackAt(q, index)
    }
  }

  fun addToQueue(track: MusicTrack) {
    val state = _state.value
    if (state.currentTrack == null) {
      playTrack(track)
      return
    }
    if (state.queue.any { it.videoId == track.videoId }) {
      onMessage?.invoke("Ya está en la cola de reproducción.")
      return
    }
    _state.update { it.copy(queue = it.queue + track) }
    onMessage?.invoke("En cola temporal: ${track.title}")
  }

  fun removeFromQueue(index: Int) {
    val state = _state.value
    if (index !in state.queue.indices || index == state.currentIndex) return
    shuffleHistory.clear()
    val newQueue = state.queue.toMutableList().apply { removeAt(index) }
    val newIndex = if (index < state.currentIndex) state.currentIndex - 1 else state.currentIndex
    _state.update { it.copy(queue = newQueue, currentIndex = newIndex) }
  }

  fun togglePlayPause() {
    val state = _state.value
    if (state.currentTrack == null) return
    // Not optimistic: isPlaying only changes when the engine confirms the
    // new state. Painting "playing" before the player actually starts hid
    // buffering and failed resumes.
    if (state.isPlaying) {
      cancelCrossfade()
      engine.pause()
    } else {
      _state.update { it.copy(playerError = null) }
      engine.play()
    }
  }

  fun seekTo(seconds: Long) {
    cancelCrossfade()
    _state.update { it.copy(positionSeconds = seconds) }
    engine.seekTo(seconds)
  }

  fun skipNext() {
    if (!crossfadeAdvancing) cancelCrossfade()
    val state = _state.value
    if (state.queue.isEmpty()) return
    val nextIndex =
      when {
        state.shuffleEnabled && state.queue.size > 1 ->
          nextShuffleIndex(
            queueSize = state.queue.size,
            currentIndex = state.currentIndex,
            previousIndex = shuffleHistory.lastOrNull(),
          ) ?: return
        state.currentIndex + 1 < state.queue.size -> state.currentIndex + 1
        state.repeatMode == RepeatMode.ALL -> 0
        else -> return
      }
    if (nextIndex != state.currentIndex) pushShuffleHistory(state.currentIndex)
    startPlaybackAt(state.queue, nextIndex)
  }

  fun skipPrevious() {
    cancelCrossfade()
    val state = _state.value
    if (state.queue.isEmpty()) return
    if (state.positionSeconds > 4L) {
      seekTo(0L)
      return
    }
    // In shuffle, "previous" is the track that actually played before,
    // not the sequential neighbour in the list.
    if (state.shuffleEnabled && shuffleHistory.isNotEmpty()) {
      val historyIndex = shuffleHistory.removeLast()
      if (historyIndex in state.queue.indices && historyIndex != state.currentIndex) {
        startPlaybackAt(state.queue, historyIndex)
        return
      }
    }
    val prevIndex =
      previousSequentialIndex(
        queueSize = state.queue.size,
        currentIndex = state.currentIndex,
        repeatAll = state.repeatMode == RepeatMode.ALL,
      )
    startPlaybackAt(state.queue, prevIndex)
  }

  fun setShuffleEnabled(enabled: Boolean) {
    _state.update { it.copy(shuffleEnabled = enabled) }
    if (!enabled) shuffleHistory.clear()
  }

  fun toggleShuffle() = setShuffleEnabled(!_state.value.shuffleEnabled)

  fun setRepeatMode(mode: RepeatMode) {
    _state.update { it.copy(repeatMode = mode) }
  }

  fun cycleRepeatMode() {
    setRepeatMode(
      when (_state.value.repeatMode) {
        RepeatMode.OFF -> RepeatMode.ALL
        RepeatMode.ALL -> RepeatMode.ONE
        RepeatMode.ONE -> RepeatMode.OFF
      }
    )
  }

  /** Video mode is a UI choice; the engine reloads the current track. */
  fun setVideoMode(enabled: Boolean) {
    videoMode = enabled
    _state.update { it.copy(playerError = null) }
    engine.setVideoMode(
      videoMode = enabled,
      currentPositionSec = _state.value.positionSeconds,
      quality = quality,
    )
  }

  /** Applies a quality change, reloading the current track if it matters. */
  fun updateQuality(newQuality: AudioQuality) {
    quality = newQuality
    engine.updateQuality(newQuality, _state.value.positionSeconds)
  }

  /**
   * Natural-end crossfade with true overlap: preload the incoming track on
   * the engine's second player ~20 s before the end, then play both with
   * equal-power ramps during the configured window and promote the incoming
   * track onto the session player. If the incoming track is not ready when
   * the window opens (slow resolve, HLS hiccup), degrade to the previous
   * volume ramp instead of leaving a gap. Manual skips stay instant;
   * WebView/video mode never arms (no volume we own there).
   */
  private fun maybeArmCrossfade(positionSeconds: Long, durationSeconds: Long) {
    val state = _state.value
    val track = state.currentTrack ?: return
    if (crossfadeArmedForVideoId == track.videoId) return
    val canAdvance =
      canAdvanceQueue(
        queueSize = state.queue.size,
        currentIndex = state.currentIndex,
        shuffleEnabled = state.shuffleEnabled,
        repeatAll = state.repeatMode == RepeatMode.ALL,
      )
    val prepare =
      !state.isWebStageActive &&
        CrossfadeMath.shouldPrepareOverlap(
          positionSeconds = positionSeconds,
          durationSeconds = durationSeconds,
          crossfadeSeconds = crossfadeSeconds,
          canAdvance = canAdvance,
          repeatOne = state.repeatMode == RepeatMode.ONE,
          isPlaying = state.isPlaying,
        )
    if (prepare && overlapPreparedForVideoId != track.videoId) {
      val nextIndex = peekNextIndex(state) ?: return
      val nextTrack = state.queue.getOrNull(nextIndex) ?: return
      overlapPreparedForVideoId = track.videoId
      overlapNextIndex = nextIndex
      overlapPrepareJob?.cancel()
      overlapPrepareJob =
        scope.launch {
          engine.prepareOverlap(
            videoId = nextTrack.videoId,
            quality = quality,
            title = nextTrack.title,
            artist = nextTrack.artist,
            artworkUrl = nextTrack.highResThumbnailUrl,
          )
        }
    }
    val arm =
      !state.isWebStageActive &&
        CrossfadeMath.shouldArm(
          positionSeconds = positionSeconds,
          durationSeconds = durationSeconds,
          crossfadeSeconds = crossfadeSeconds,
          canAdvance = canAdvance,
          repeatOne = state.repeatMode == RepeatMode.ONE,
          isPlaying = state.isPlaying,
        )
    if (!arm) return
    crossfadeArmedForVideoId = track.videoId
    val remainingMs = ((durationSeconds - positionSeconds) * 1000L).coerceAtLeast(250L)
    val nextIndex = overlapNextIndex ?: peekNextIndex(state)
    val nextTrack = nextIndex?.let { state.queue.getOrNull(it) }
    val overlapStarted =
      nextTrack != null &&
        engine.isOverlapReady(nextTrack.videoId) &&
        engine.startOverlap(nextTrack.videoId)
    if (overlapStarted && nextIndex != null) {
      overlapActive = true
      overlapNextIndex = nextIndex
      engine.rampVolumeTo(0f, remainingMs)
      engine.rampOverlapVolumeTo(1f, remainingMs)
      crossfadeJob?.cancel()
      crossfadeJob =
        scope.launch {
          delay(remainingMs)
          promoteOverlap(track.videoId)
        }
      return
    }
    // Fallback: previous volume-ramp transition on the single player.
    engine.stopOverlap()
    overlapPreparedForVideoId = null
    overlapNextIndex = null
    engine.rampVolumeTo(0f, remainingMs)
    crossfadeJob?.cancel()
    crossfadeJob =
      scope.launch {
        delay(remainingMs)
        // Only advance if the same track is still current and playing; a
        // pause/seek/skip in between cancels this job and restores volume.
        val now = _state.value
        if (now.currentTrack?.videoId == track.videoId && now.isPlaying) {
          crossfadeAdvancing = true
          skipNext()
          crossfadeAdvancing = false
          engine.rampVolumeTo(1f, crossfadeSeconds * 1000L)
        } else {
          engine.resetVolume()
        }
        crossfadeArmedForVideoId = null
      }
  }

  /** Next index without advancing; in shuffle the choice is made once here. */
  private fun peekNextIndex(state: QueuePlaybackState): Int? =
    when {
      state.queue.isEmpty() -> null
      state.shuffleEnabled && state.queue.size > 1 ->
        nextShuffleIndex(
          queueSize = state.queue.size,
          currentIndex = state.currentIndex,
          previousIndex = shuffleHistory.lastOrNull(),
        )
      state.currentIndex + 1 < state.queue.size -> state.currentIndex + 1
      state.repeatMode == RepeatMode.ALL -> 0
      else -> null
    }

  /**
   * Ends the overlap: the incoming track reloads on the session player at
   * the position it reached under the fade, so session, metadata, lyrics
   * and ticker switch exactly once. The reload resolves from the offline
   * file or the extractor cache the preload just warmed.
   */
  private fun promoteOverlap(outgoingVideoId: String) {
    val state = _state.value
    val nextIndex = overlapNextIndex
    val position = engine.overlapPositionSeconds()
    overlapActive = false
    overlapPreparedForVideoId = null
    overlapNextIndex = null
    crossfadeArmedForVideoId = null
    engine.stopOverlap()
    engine.resetVolume()
    if (state.currentTrack?.videoId != outgoingVideoId || nextIndex == null) return
    if (nextIndex !in state.queue.indices) return
    if (nextIndex != state.currentIndex) pushShuffleHistory(state.currentIndex)
    startPlaybackAt(state.queue, nextIndex, startAtSeconds = position)
  }

  /** Cancels a pending/active crossfade and restores full volume. */
  private fun cancelCrossfade() {
    crossfadeJob?.cancel()
    crossfadeJob = null
    overlapPrepareJob?.cancel()
    overlapPrepareJob = null
    overlapActive = false
    overlapPreparedForVideoId = null
    overlapNextIndex = null
    crossfadeArmedForVideoId = null
    engine.stopOverlap()
    engine.resetVolume()
  }

  private fun handleTrackEnded() {
    // Outgoing track ended inside the overlap window: promote now instead
    // of advancing past the incoming track that is already sounding.
    if (overlapActive) {
      crossfadeJob?.cancel()
      _state.value.currentTrack?.videoId?.let { promoteOverlap(it) }
      return
    }
    val state = _state.value
    if (state.repeatMode == RepeatMode.ONE && state.currentTrack != null) {
      seekTo(0L)
      engine.play()
      return
    }
    skipNext()
  }

  private fun pushShuffleHistory(index: Int) {
    if (index < 0) return
    shuffleHistory.addLast(index)
    while (shuffleHistory.size > MAX_SHUFFLE_HISTORY) shuffleHistory.removeFirst()
  }

  private fun startPlaybackAt(
    queue: List<MusicTrack>,
    index: Int,
    startAtSeconds: Long = 0L,
  ) {
    val track = queue.getOrNull(index) ?: return
    historyRecordedForCurrentStart = false
    val isOffline = audioCacheManager.getOfflineFile(track.videoId) != null
    _state.update {
      it.copy(
        currentTrack = track,
        queue = queue,
        currentIndex = index,
        isBuffering = !isOffline,
        isPlaying = false,
        isOfflineCachePlayback = isOffline,
        positionSeconds = startAtSeconds,
        durationSeconds = track.durationSeconds,
        playerError = null,
      )
    }
    PlaybackBridge.startService(appContext)
    engine.loadTrack(
      videoId = track.videoId,
      videoMode = videoMode,
      quality = quality,
      startAtSeconds = startAtSeconds,
      title = track.title,
      artist = track.artist,
      artworkUrl = track.highResThumbnailUrl,
    )
  }

  private companion object {
    const val MAX_SHUFFLE_HISTORY = 100
  }
}
