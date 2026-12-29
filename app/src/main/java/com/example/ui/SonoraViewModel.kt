package com.example.ui

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import com.google.common.util.concurrent.ListenableFuture
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.cache.AudioCacheManager
import com.example.data.lyrics.LyricsDoc
import com.example.data.lyrics.LyricsRepository
import com.example.data.cache.CachedTrackEntry
import com.example.data.model.AudioQuality
import com.example.data.model.MusicTrack
import com.example.data.model.ThemeMode
import com.example.data.preferences.SettingsRepository
import com.example.data.preferences.SonoraSettings
import com.example.data.repository.YouTubeMusicRepository
import com.example.player.EngineCallbacks
import com.example.player.PlaybackBridge
import com.example.player.YouTubePlayerEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class RepeatMode {
  OFF,
  ALL,
  ONE,
}

data class MusicGenre(val label: String, val query: String)

data class PlayerUiState(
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
  val isVideoMode: Boolean = false,
  val isWebStageActive: Boolean = false,
  val isExpanded: Boolean = false,
  val playerError: String? = null,
)

/**
 * Snackbar event. The incrementing [id] makes two identical texts distinct
 * values, so StateFlow re-emits and the UI shows the message again instead
 * of conflating it with the previous one.
 */
data class SnackbarMessage(val text: String, val id: Long)

/** Lyrics for the current track, loaded in the background on every play. */
sealed interface LyricsUiState {
  data object Idle : LyricsUiState
  data class Loading(val videoId: String) : LyricsUiState
  data class Ready(val videoId: String, val doc: LyricsDoc) : LyricsUiState
  data class NotFound(val videoId: String) : LyricsUiState
  data class Error(val videoId: String) : LyricsUiState
}

data class ExploreUiState(
  val selectedGenre: MusicGenre = DEFAULT_GENRES.first(),
  val isLoading: Boolean = false,
  val tracks: List<MusicTrack> = emptyList(),
  val error: String? = null,
)

data class SearchUiState(
  val query: String = "",
  val isLoading: Boolean = false,
  val results: List<MusicTrack> = emptyList(),
  val error: String? = null,
  val hasSearched: Boolean = false,
  val sessionQueries: List<String> = emptyList(),
)

val DEFAULT_GENRES =
  listOf(
    MusicGenre("Éxitos Globales", "top music hits official audio"),
    MusicGenre("Lo-Fi & Chill", "lofi hip hop chill beats"),
    MusicGenre("Pop Latino", "pop latino exitos musica"),
    MusicGenre("Rock Clásico", "rock clasico en español e ingles musica"),
    MusicGenre("Electrónica", "electronic dance synthwave music"),
    MusicGenre("Jazz & Acústico", "jazz acoustic instrumental music"),
  )

class SonoraViewModel(
  private val settingsRepo: SettingsRepository,
  private val youtubeRepo: YouTubeMusicRepository,
  appContext: Context,
) : ViewModel() {

  private val appContext: Context = appContext.applicationContext

  // Single process-wide cache manager, shared with PlaybackService.
  private val audioCacheManager: AudioCacheManager =
    PlaybackBridge.audioCacheManager(this.appContext)

  val settingsState: StateFlow<SonoraSettings> =
    settingsRepo.settingsFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.Eagerly,
      initialValue = SonoraSettings(),
    )

  val cachedTracksState: StateFlow<List<CachedTrackEntry>> = audioCacheManager.cachedTracks

  private val _exploreState = MutableStateFlow(ExploreUiState())
  val exploreState: StateFlow<ExploreUiState> = _exploreState.asStateFlow()

  private val _searchState = MutableStateFlow(SearchUiState())
  val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

  private val _playerState = MutableStateFlow(PlayerUiState())
  val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

  private val _snackbarMessage = MutableStateFlow<SnackbarMessage?>(null)
  val snackbarMessage: StateFlow<SnackbarMessage?> = _snackbarMessage.asStateFlow()
  private var snackbarSequence = 0L

  /**
   * Indices played before the current one within the same queue, most recent
   * last. Lets skipPrevious in shuffle return to the track that actually
   * played before instead of the sequential neighbour. Cleared whenever the
   * queue identity changes (new queue, removal, related expansion).
   */
  private val shuffleHistory = ArrayDeque<Int>()

  private var consecutiveRestrictedErrors = 0
  private var exploreJob: Job? = null
  private var searchJob: Job? = null
  private var lyricsJob: Job? = null

  private val lyricsRepository = LyricsRepository(appContext)

  private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
  val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

  /**
   * Engine owned by PlaybackService via PlaybackBridge (Fase 2B). The UI
   * registers callbacks and drives loading/queue; the service owns the
   * session, notification and background lifetime.
   */
  val playerEngine: YouTubePlayerEngine = PlaybackBridge.engine(appContext)

  private var controllerFuture: ListenableFuture<MediaController>? = null

  init {
    PlaybackBridge.onSkipNext = { skipNext() }
    PlaybackBridge.onSkipPrevious = { skipPrevious() }
    playerEngine.callbacks =
      EngineCallbacks(
        onReadyChanged = { ready -> _playerState.update { it.copy(isEngineReady = ready) } },
      onPlaybackStateChanged = { playing, buffering ->
        if (playing) consecutiveRestrictedErrors = 0
        _playerState.update { it.copy(isPlaying = playing, isBuffering = buffering) }
      },
      onProgressChanged = { current, duration ->
        _playerState.update { state ->
          val effectiveDuration =
            if (duration > 0L) duration else state.currentTrack?.durationSeconds ?: 0L
          state.copy(positionSeconds = current, durationSeconds = effectiveDuration)
        }
      },
      onTrackEnded = { handleTrackEnded() },
      onPlaybackConfirmed = { videoId, cacheableUrl, headers, isHls, isOfflineHit ->
        _playerState.update { it.copy(isOfflineCachePlayback = isOfflineHit) }
        val track =
          _playerState.value.currentTrack?.takeIf { it.videoId == videoId }
            ?: _playerState.value.queue.firstOrNull { it.videoId == videoId }
        if (track != null) {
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
        val state = _playerState.value
        val nextTrack =
          if (state.shuffleEnabled) null else state.queue.getOrNull(state.currentIndex + 1)
        if (nextTrack != null) {
          playerEngine.prefetchNextTrack(nextTrack.videoId, settingsState.value.audioQuality)
        }
      },
      onPlaybackError = { msg, isEmbedRestricted ->
        val state = _playerState.value
        val canAutoAdvance =
          isEmbedRestricted &&
            consecutiveRestrictedErrors < 2 &&
            (state.currentIndex + 1 < state.queue.size ||
              (state.shuffleEnabled && state.queue.size > 1))
        if (canAutoAdvance) {
          consecutiveRestrictedErrors++
          showMessage("Pista no disponible; pasando a la siguiente…")
          skipNext()
        } else {
          _playerState.update {
            it.copy(isPlaying = false, isBuffering = false, playerError = msg)
          }
        }
      },
        onWebStageActiveChanged = { active ->
          _playerState.update { it.copy(isWebStageActive = active) }
        },
      )
    connectMediaController()
    loadGenre(DEFAULT_GENRES.first())
  }

  /**
   * Binds to PlaybackService through a MediaController. The controller is
   * what lets Media3 start the service, post the media notification and
   * promote it to foreground when playback begins. Transport state still
   * reaches the UI through EngineCallbacks.
   */
  private fun connectMediaController() {
    PlaybackBridge.startService(appContext)
    val future =
      MediaController.Builder(appContext, PlaybackBridge.sessionToken(appContext)).buildAsync()
    controllerFuture = future
    future.addListener(
      {
        runCatching { future.get() }
          .onSuccess { _playerState.update { it.copy(isEngineReady = true) } }
      },
      ContextCompat.getMainExecutor(appContext),
    )
  }

  fun setThemeMode(mode: ThemeMode) {
    viewModelScope.launch { settingsRepo.setThemeMode(mode) }
  }

  fun setAudioQuality(quality: AudioQuality) {
    viewModelScope.launch {
      settingsRepo.setAudioQuality(quality)
      playerEngine.updateQuality(quality, _playerState.value.positionSeconds)
      showMessage("Calidad ajustada a: ${quality.label}")
    }
  }

  fun selectGenre(genre: MusicGenre) {
    loadGenre(genre)
  }

  fun retryExplore() {
    loadGenre(_exploreState.value.selectedGenre)
  }

  private fun loadGenre(genre: MusicGenre) {
    _exploreState.update { it.copy(selectedGenre = genre, isLoading = true, error = null) }
    exploreJob?.cancel()
    exploreJob =
      viewModelScope.launch {
        youtubeRepo
          .searchTracks(genre.query)
          .onSuccess { tracks ->
            if (!isActive) return@onSuccess
          _exploreState.update {
            it.copy(isLoading = false, tracks = tracks, error = null)
          }
          // No silent prefetch of the first track: resolving a stream for a
          // genre the user may never play spends data without any tap.
        }
        .onFailure { err ->
          _exploreState.update {
            it.copy(
              isLoading = false,
              error = err.localizedMessage ?: "No se pudo conectar con YouTube.",
            )
          }
        }
    }
  }

  fun updateSearchQuery(newQuery: String) {
    _searchState.update { it.copy(query = newQuery) }
  }

  fun submitSearch(explicitQuery: String? = null) {
    val q = (explicitQuery ?: _searchState.value.query).trim()
    if (q.isEmpty()) return
    _searchState.update { state ->
      val updatedSession =
        (listOf(q) + state.sessionQueries.filterNot { it.equals(q, ignoreCase = true) }).take(6)
      state.copy(
        query = q,
        isLoading = true,
        error = null,
        hasSearched = true,
        sessionQueries = updatedSession,
      )
    }
    searchJob?.cancel()
    searchJob =
      viewModelScope.launch {
        youtubeRepo
          .searchTracks(q)
          .onSuccess { tracks ->
            if (!isActive) return@onSuccess
            _searchState.update { it.copy(isLoading = false, results = tracks, error = null) }
          }
        .onFailure { err ->
          _searchState.update {
            it.copy(
              isLoading = false,
              error = err.localizedMessage ?: "Error al buscar en YouTube.",
            )
          }
        }
    }
  }

  fun clearSearch() {
    _searchState.update {
      it.copy(query = "", results = emptyList(), error = null, hasSearched = false)
    }
  }

  fun clearSessionQueries() {
    _searchState.update { it.copy(sessionQueries = emptyList()) }
  }

  fun removeCachedTrack(videoId: String) {
    audioCacheManager.removeCachedTrack(videoId)
    showMessage("Pista eliminada de la caché")
  }

  fun clearAllCache() {
    audioCacheManager.clearAllCache()
    showMessage("Caché vaciada")
  }

  fun playTrack(track: MusicTrack, queueTracks: List<MusicTrack> = emptyList()) {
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

    if (effectiveQueue.size == 1 && audioCacheManager.getOfflineFile(track.videoId) == null) {
      viewModelScope.launch {
        youtubeRepo.getRelatedTracks(track.videoId).onSuccess { related ->
          if (related.isNotEmpty()) {
            _playerState.update { state ->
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
        }
      }
    }
  }

  fun playQueueIndex(index: Int) {
    consecutiveRestrictedErrors = 0
    val state = _playerState.value
    val q = state.queue
    if (index in q.indices) {
      if (index != state.currentIndex) pushShuffleHistory(state.currentIndex)
      startPlaybackAt(q, index)
    }
  }

  private fun pushShuffleHistory(index: Int) {
    if (index < 0) return
    shuffleHistory.addLast(index)
    while (shuffleHistory.size > MAX_SHUFFLE_HISTORY) shuffleHistory.removeFirst()
  }

  fun addToQueue(track: MusicTrack) {
    val state = _playerState.value
    if (state.currentTrack == null) {
      playTrack(track)
      return
    }
    if (state.queue.any { it.videoId == track.videoId }) {
      showMessage("Ya está en la cola de reproducción.")
      return
    }
    _playerState.update { it.copy(queue = it.queue + track) }
    showMessage("En cola temporal: ${track.title}")
  }

  fun removeFromQueue(index: Int) {
    val state = _playerState.value
    if (index !in state.queue.indices || index == state.currentIndex) return
    shuffleHistory.clear()
    val newQueue = state.queue.toMutableList().apply { removeAt(index) }
    val newIndex = if (index < state.currentIndex) state.currentIndex - 1 else state.currentIndex
    _playerState.update { it.copy(queue = newQueue, currentIndex = newIndex) }
  }

  private fun startPlaybackAt(queue: List<MusicTrack>, index: Int) {
    val track = queue.getOrNull(index) ?: return
    val isOffline = audioCacheManager.getOfflineFile(track.videoId) != null
    _playerState.update {
      it.copy(
        currentTrack = track,
        queue = queue,
        currentIndex = index,
        isBuffering = !isOffline,
        isPlaying = false,
        isOfflineCachePlayback = isOffline,
        positionSeconds = 0L,
        durationSeconds = track.durationSeconds,
        playerError = null,
      )
    }
    // Lyrics are fetched on demand when the panel opens, not on every
    // play: title/artist only leave the device if the user asks for them.
    lyricsJob?.cancel()
    _lyricsState.value = LyricsUiState.Idle
    PlaybackBridge.startService(appContext)
    playerEngine.loadTrack(
      videoId = track.videoId,
      videoMode = _playerState.value.isVideoMode,
      quality = settingsState.value.audioQuality,
      startAtSeconds = 0L,
      title = track.title,
      artist = track.artist,
      artworkUrl = track.highResThumbnailUrl,
    )
  }

  /**
   * Fetches synced lyrics for [track] without blocking playback. A new
   * track cancels the previous fetch, and results only land if the track
   * is still current, so a slow answer never paints over the next song.
   */
  private fun loadLyrics(track: MusicTrack) {
    lyricsJob?.cancel()
    _lyricsState.value = LyricsUiState.Loading(track.videoId)
    lyricsJob =
      viewModelScope.launch {
        lyricsRepository.fetchLyrics(track)
          .onSuccess { doc ->
            if (_playerState.value.currentTrack?.videoId != track.videoId) return@onSuccess
            _lyricsState.value =
              if (doc == null) LyricsUiState.NotFound(track.videoId)
              else LyricsUiState.Ready(track.videoId, doc)
          }
          .onFailure {
            if (_playerState.value.currentTrack?.videoId == track.videoId) {
              _lyricsState.value = LyricsUiState.Error(track.videoId)
            }
          }
      }
  }

  fun retryLyrics() {
    _playerState.value.currentTrack?.let { loadLyrics(it) }
  }

  /** Called when the lyrics panel opens; no-op if already loaded/loading. */
  fun ensureLyricsLoaded() {
    val track = _playerState.value.currentTrack ?: return
    val state = _lyricsState.value
    val alreadyForTrack =
      when (state) {
        is LyricsUiState.Loading -> state.videoId == track.videoId
        is LyricsUiState.Ready -> state.videoId == track.videoId
        is LyricsUiState.NotFound -> state.videoId == track.videoId
        else -> false
      }
    if (!alreadyForTrack) loadLyrics(track)
  }

  fun togglePlayPause() {
    val state = _playerState.value
    if (state.currentTrack == null) return
    // Not optimistic: isPlaying only changes when the engine confirms the
    // new state through onPlaybackStateChanged. Painting "playing" before
    // the player actually starts hid buffering and failed resumes.
    if (state.isPlaying) {
      playerEngine.pause()
    } else {
      _playerState.update { it.copy(playerError = null) }
      playerEngine.play()
    }
  }

  fun seekTo(seconds: Long) {
    _playerState.update { it.copy(positionSeconds = seconds) }
    playerEngine.seekTo(seconds)
  }

  fun skipNext() {
    val state = _playerState.value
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
    val state = _playerState.value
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

  private fun handleTrackEnded() {
    val state = _playerState.value
    if (state.repeatMode == RepeatMode.ONE && state.currentTrack != null) {
      seekTo(0L)
      playerEngine.play()
      return
    }
    skipNext()
  }

  fun toggleShuffle() {
    _playerState.update { it.copy(shuffleEnabled = !it.shuffleEnabled) }
    if (!_playerState.value.shuffleEnabled) shuffleHistory.clear()
  }

  fun cycleRepeatMode() {
    _playerState.update { state ->
      val next =
        when (state.repeatMode) {
          RepeatMode.OFF -> RepeatMode.ALL
          RepeatMode.ALL -> RepeatMode.ONE
          RepeatMode.ONE -> RepeatMode.OFF
        }
      state.copy(repeatMode = next)
    }
  }

  fun setVideoMode(enabled: Boolean) {
    val curPos = _playerState.value.positionSeconds
    _playerState.update { it.copy(isVideoMode = enabled, playerError = null) }
    playerEngine.setVideoMode(
      videoMode = enabled,
      currentPositionSec = curPos,
      quality = settingsState.value.audioQuality,
    )
  }

  fun setPlayerExpanded(expanded: Boolean) {
    _playerState.update { it.copy(isExpanded = expanded) }
  }

  fun clearSnackbar() {
    _snackbarMessage.value = null
  }

  private fun showMessage(msg: String) {
    _snackbarMessage.value = SnackbarMessage(text = msg, id = ++snackbarSequence)
  }

  override fun onCleared() {
    // The engine belongs to PlaybackService now: unregister UI callbacks and
    // release the controller, but never destroy the player here or
    // background playback would die with the UI.
    playerEngine.callbacks = EngineCallbacks()
    PlaybackBridge.onSkipNext = null
    PlaybackBridge.onSkipPrevious = null
    controllerFuture?.let { MediaController.releaseFuture(it) }
    controllerFuture = null
    super.onCleared()
  }

  private companion object {
    const val MAX_SHUFFLE_HISTORY = 100
  }
}
