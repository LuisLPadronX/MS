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
import com.example.data.downloads.DownloadEntry
import com.example.data.downloads.DownloadManager
import com.example.data.history.HistoryRepository
import com.example.data.history.HistoryState
import com.example.data.library.LibraryRepository
import com.example.data.library.LibraryState
import com.example.data.model.AudioQuality
import com.example.data.model.MusicTrack
import com.example.data.model.ThemeMode
import com.example.data.preferences.SettingsRepository
import com.example.data.preferences.SonoraSettings
import com.example.data.repository.YouTubeMusicRepository
import com.example.player.EqPreset
import com.example.player.EqUiState
import com.example.player.PlaybackBridge
import com.example.player.presetGainsMb
import com.example.player.QueueController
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

  private val downloadManager: DownloadManager = PlaybackBridge.downloadManager(appContext)

  val downloadsState: StateFlow<List<DownloadEntry>> = downloadManager.downloads

  // Local library (favorites + playlists): private on-device JSON, no sync.
  private val libraryRepository = LibraryRepository(appContext)

  val libraryState: StateFlow<LibraryState> = libraryRepository.state

  // Local play history: shared with the service side via PlaybackBridge, so
  // confirmed plays recorded headless show up here without a reload.
  private val historyRepository: HistoryRepository =
    PlaybackBridge.historyRepository(appContext)

  val historyState: StateFlow<HistoryState> = historyRepository.state

  private val _exploreState = MutableStateFlow(ExploreUiState())
  val exploreState: StateFlow<ExploreUiState> = _exploreState.asStateFlow()

  private val _searchState = MutableStateFlow(SearchUiState())
  val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

  private val _playerState = MutableStateFlow(PlayerUiState())
  val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

  private val _snackbarMessage = MutableStateFlow<SnackbarMessage?>(null)
  val snackbarMessage: StateFlow<SnackbarMessage?> = _snackbarMessage.asStateFlow()
  private var snackbarSequence = 0L

  private var exploreJob: Job? = null
  private var searchJob: Job? = null
  private var lyricsJob: Job? = null

  private val lyricsRepository = LyricsRepository(appContext)

  private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
  val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

  private val _eqState = MutableStateFlow(EqUiState())
  val eqState: StateFlow<EqUiState> = _eqState.asStateFlow()

  /**
   * Engine owned by PlaybackService via PlaybackBridge (Fase 2B), exposed
   * for the WebView stage host. Queue, loading and playback state belong to
   * [queueController] since Fase 2C; this ViewModel sends commands and
   * merges its state with UI-local flags (expanded, video mode).
   */
  val playerEngine: YouTubePlayerEngine = PlaybackBridge.engine(appContext)

  private val queueController: QueueController = PlaybackBridge.queueController(appContext)

  private var controllerFuture: ListenableFuture<MediaController>? = null

  init {
    queueController.onMessage = { showMessage(it) }
    // Quality for loads comes from settings; keep the controller in sync
    // without reloading on the initial emission.
    viewModelScope.launch {
      settingsState.collect { settings ->
        queueController.quality = settings.audioQuality
        queueController.crossfadeSeconds = settings.crossfadeSeconds
        downloadManager.quality = settings.audioQuality
        downloadManager.wifiOnly = settings.downloadsWifiOnly
        historyRepository.setRecordingEnabled(settings.historyEnabled)
        applyAudioFx(settings)
      }
    }
    // Merge queue/playback state owned by the service side into UI state.
    var lastVideoId: String? = null
    viewModelScope.launch {
      queueController.state.collect { queue ->
        if (queue.currentTrack?.videoId != lastVideoId) {
          lastVideoId = queue.currentTrack?.videoId
          // Lyrics are fetched on demand when the panel opens, not on every
          // play: title/artist only leave the device if the user asks.
          lyricsJob?.cancel()
          _lyricsState.value = LyricsUiState.Idle
        }
        _playerState.update { ui ->
          ui.copy(
            currentTrack = queue.currentTrack,
            queue = queue.queue,
            currentIndex = queue.currentIndex,
            isPlaying = queue.isPlaying,
            isBuffering = queue.isBuffering,
            isEngineReady = queue.isEngineReady,
            isOfflineCachePlayback = queue.isOfflineCachePlayback,
            positionSeconds = queue.positionSeconds,
            durationSeconds = queue.durationSeconds,
            shuffleEnabled = queue.shuffleEnabled,
            repeatMode = queue.repeatMode,
            isWebStageActive = queue.isWebStageActive,
            playerError = queue.playerError,
          )
        }
      }
    }
    connectMediaController()
    loadGenre(DEFAULT_GENRES.first())
  }

  /**
   * Binds to PlaybackService through a MediaController. The controller is
   * what lets Media3 start the service, post the media notification and
   * promote it to foreground when playback begins. Transport state reaches
   * the UI through the QueueController state flow.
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
      queueController.updateQuality(quality)
      showMessage("Calidad ajustada a: ${quality.label}")
    }
  }

  /**
   * Applies persisted EQ/crossfade settings to the service-side effect and
   * publishes the device band layout for the settings UI. Gains saved for a
   * different band count fall back to the preset curve for this device.
   */
  private fun applyAudioFx(settings: SonoraSettings) {
    val equalizer = PlaybackBridge.equalizer(appContext)
    val preset =
      EqPreset.entries.firstOrNull { it.name == settings.eqPreset } ?: EqPreset.FLAT
    val gains =
      if (settings.eqGainsMb.size == equalizer.bands.size) settings.eqGainsMb
      else presetGainsMb(preset, equalizer.bands.size)
    equalizer.apply(settings.eqEnabled, gains)
    _eqState.value =
      EqUiState(
        available = equalizer.available,
        bands = equalizer.bands,
        enabled = settings.eqEnabled,
        preset = preset,
        gainsMb = gains,
        crossfadeSeconds = settings.crossfadeSeconds,
      )
  }

  fun setEqEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsRepo.setEqEnabled(enabled) }
  }

  fun setEqPreset(preset: EqPreset) {
    val gains = presetGainsMb(preset, _eqState.value.bands.size)
    viewModelScope.launch { settingsRepo.setEqPreset(preset.name, gains) }
  }

  fun setEqBandGain(index: Int, gainMb: Int) {
    val gains = _eqState.value.gainsMb.toMutableList()
    if (index !in gains.indices) return
    gains[index] = gainMb
    viewModelScope.launch { settingsRepo.setEqGains(gains) }
  }

  fun setCrossfadeSeconds(seconds: Int) {
    viewModelScope.launch { settingsRepo.setCrossfadeSeconds(seconds) }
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

  fun downloadTrack(track: MusicTrack) {
    if (downloadManager.isDownloaded(track.videoId)) {
      showMessage("Ya está descargada: ${track.title}")
      return
    }
    downloadManager.enqueue(track)
    showMessage("Descargando: ${track.title}")
  }

  /** Downloads a whole list (current queue, genre or search results). */
  fun downloadTracks(tracks: List<MusicTrack>) {
    val pending = tracks.filterNot { downloadManager.isDownloaded(it.videoId) }
    if (pending.isEmpty()) {
      showMessage("Todo eso ya está descargado.")
      return
    }
    downloadManager.enqueueAll(pending)
    showMessage("Descargando ${pending.size} pistas…")
  }

  fun toggleFavorite(track: MusicTrack) {
    val nowFavorite = libraryRepository.toggleFavorite(track)
    showMessage(
      if (nowFavorite) "Añadida a favoritos: ${track.title}"
      else "Quitada de favoritos: ${track.title}"
    )
  }

  fun createPlaylist(name: String) {
    val playlist = libraryRepository.createPlaylist(name)
    showMessage(
      if (playlist != null) "Playlist creada: ${playlist.name}"
      else "Ponle un nombre a la playlist."
    )
  }

  fun createPlaylistWithTrack(track: MusicTrack, name: String) {
    val playlist = libraryRepository.createPlaylist(name, initialTrack = track)
    showMessage(
      if (playlist != null) "Playlist creada con la pista: ${playlist.name}"
      else "Ponle un nombre a la playlist."
    )
  }

  fun renamePlaylist(playlistId: String, name: String) {
    libraryRepository.renamePlaylist(playlistId, name)
    showMessage("Playlist renombrada")
  }

  fun deletePlaylist(playlistId: String) {
    libraryRepository.deletePlaylist(playlistId)
    showMessage("Playlist eliminada")
  }

  fun addTrackToPlaylist(track: MusicTrack, playlistId: String) {
    val playlistName = libraryState.value.playlistById(playlistId)?.name
    val added = libraryRepository.addTrackToPlaylist(playlistId, track)
    showMessage(
      when {
        playlistName == null -> "Esa playlist ya no existe."
        added -> "Añadida a «$playlistName»: ${track.title}"
        else -> "Ya está en «$playlistName»."
      }
    )
  }

  fun removeTrackFromPlaylist(playlistId: String, videoId: String) {
    libraryRepository.removeTrackFromPlaylist(playlistId, videoId)
    showMessage("Pista quitada de la playlist")
  }

  fun cancelDownload(videoId: String) = downloadManager.cancel(videoId)

  fun retryDownload(videoId: String) = downloadManager.retry(videoId)

  fun removeDownload(videoId: String) {
    downloadManager.remove(videoId)
    showMessage("Descarga eliminada")
  }

  fun setDownloadsWifiOnly(enabled: Boolean) {
    viewModelScope.launch { settingsRepo.setDownloadsWifiOnly(enabled) }
  }

  fun setHistoryEnabled(enabled: Boolean) {
    // Apply at once so the very next confirmed play honours the toggle even
    // before DataStore emits; the settings collector keeps it in sync and
    // the repository persists the flag for headless starts.
    historyRepository.setRecordingEnabled(enabled)
    viewModelScope.launch { settingsRepo.setHistoryEnabled(enabled) }
    showMessage(
      if (enabled) "Historial activado: se registrarán tus reproducciones."
      else "Historial pausado: no se registrará nada nuevo."
    )
  }

  fun clearHistory() {
    historyRepository.clear()
    showMessage("Historial borrado")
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
    val wantsRelated = queueController.playTrack(track, queueTracks)
    if (wantsRelated) {
      // Related expansion needs the repository, which stays UI-side; the
      // queue itself already lives in the service and never waits on this.
      viewModelScope.launch {
        youtubeRepo.getRelatedTracks(track.videoId).onSuccess { related ->
          queueController.expandWithRelated(track, related)
        }
      }
    }
  }

  fun playQueueIndex(index: Int) = queueController.playQueueIndex(index)

  fun addToQueue(track: MusicTrack) = queueController.addToQueue(track)

  fun removeFromQueue(index: Int) = queueController.removeFromQueue(index)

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

  fun togglePlayPause() = queueController.togglePlayPause()

  fun seekTo(seconds: Long) = queueController.seekTo(seconds)

  fun skipNext() = queueController.skipNext()

  fun skipPrevious() = queueController.skipPrevious()

  fun toggleShuffle() = queueController.toggleShuffle()

  fun cycleRepeatMode() = queueController.cycleRepeatMode()

  fun setVideoMode(enabled: Boolean) {
    _playerState.update { it.copy(isVideoMode = enabled) }
    queueController.setVideoMode(enabled)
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
    // Engine and queue belong to PlaybackService: drop only the UI message
    // sink and the controller binding. Clearing engine callbacks or the
    // queue here would kill background playback with the UI (Fase 2C).
    queueController.onMessage = null
    controllerFuture?.let { MediaController.releaseFuture(it) }
    controllerFuture = null
    super.onCleared()
  }
}
