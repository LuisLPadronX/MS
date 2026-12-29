package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.GlassNavDestination
import com.example.ui.components.LiquidGlassBackdrop
import com.example.ui.components.LiquidGlassNavBar
import com.example.ui.components.LiquidGlassNavRail
import com.example.ui.components.LiquidGlassSnackbar
import com.example.ui.components.MiniPlayerBar
import com.example.ui.components.PersistentYouTubeStageHost
import com.example.ui.components.rememberArtworkTint
import com.example.ui.screens.CacheScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.ExploreScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen

enum class SonoraTab(
  val label: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
) {
  EXPLORE("Explorar", Icons.Rounded.Explore, Icons.Outlined.Explore),
  SEARCH("Buscar", Icons.Rounded.Search, Icons.Outlined.Search),
  LIBRARY("Biblioteca", Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
  CACHE("Descargas", Icons.Rounded.Download, Icons.Outlined.Download),
  SETTINGS("Ajustes", Icons.Rounded.Settings, Icons.Outlined.Settings),
}

@Composable
fun SonoraAppRoot(viewModel: SonoraViewModel) {
  val settings by viewModel.settingsState.collectAsStateWithLifecycle()
  val cachedEntries by viewModel.cachedTracksState.collectAsStateWithLifecycle()
  val downloads by viewModel.downloadsState.collectAsStateWithLifecycle()
  val library by viewModel.libraryState.collectAsStateWithLifecycle()
  val history by viewModel.historyState.collectAsStateWithLifecycle()
  val exploreState by viewModel.exploreState.collectAsStateWithLifecycle()
  val searchState by viewModel.searchState.collectAsStateWithLifecycle()
  val playerState by viewModel.playerState.collectAsStateWithLifecycle()
  val lyricsState by viewModel.lyricsState.collectAsStateWithLifecycle()
  val eqState by viewModel.eqState.collectAsStateWithLifecycle()
  val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

  // One extraction per track, shared by backdrop, mini-player and deck.
  val artworkTint = rememberArtworkTint(playerState.currentTrack?.highResThumbnailUrl)

  var selectedTab by remember { mutableStateOf(SonoraTab.EXPLORE) }
  val snackbarHostState = remember { SnackbarHostState() }

  // Keyed by message id: identical texts are distinct events and must show
  // again instead of being conflated with the previous snackbar.
  LaunchedEffect(snackbarMessage?.id) {
    val msg = snackbarMessage ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg.text)
    viewModel.clearSnackbar()
  }

  BackHandler(enabled = selectedTab != SonoraTab.EXPLORE && !playerState.isExpanded) {
    selectedTab = SonoraTab.EXPLORE
  }

  val navDestinations = remember {
    SonoraTab.entries.map { tab ->
      GlassNavDestination(
        key = tab,
        label = tab.label,
        selectedIcon = tab.selectedIcon,
        unselectedIcon = tab.unselectedIcon,
        testTag = "nav_tab_${tab.name.lowercase()}",
      )
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useNavRail = maxWidth >= 600.dp

    Box(modifier = Modifier.fillMaxSize()) {
      LiquidGlassBackdrop(
        artworkUrl = playerState.currentTrack?.highResThumbnailUrl,
        tint = artworkTint,
      )

      Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = {
          SnackbarHost(hostState = snackbarHostState) { data ->
            LiquidGlassSnackbar(message = data.visuals.message)
          }
        },
        bottomBar = {
          if (!useNavRail) {
            Column {
              if (playerState.currentTrack != null) {
                MiniPlayerBar(
                  state = playerState,
                  onExpand = { viewModel.setPlayerExpanded(true) },
                  onTogglePlayPause = viewModel::togglePlayPause,
                  onSkipNext = viewModel::skipNext,
                  onSkipPrevious = viewModel::skipPrevious,
                  tint = artworkTint,
                )
              }
              LiquidGlassNavBar(
                destinations = navDestinations,
                selectedKey = selectedTab,
                onSelect = { selectedTab = it },
              )
            }
          } else if (playerState.currentTrack != null) {
            Box(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
              MiniPlayerBar(
                state = playerState,
                onExpand = { viewModel.setPlayerExpanded(true) },
                onTogglePlayPause = viewModel::togglePlayPause,
                onSkipNext = viewModel::skipNext,
                onSkipPrevious = viewModel::skipPrevious,
                tint = artworkTint,
              )
            }
          }
        },
      ) { innerPadding ->
        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
          if (useNavRail) {
            LiquidGlassNavRail(
              destinations = navDestinations,
              selectedKey = selectedTab,
              onSelect = { selectedTab = it },
            )
          }

          Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            val contentPadding = PaddingValues(bottom = 12.dp)
            Crossfade(
              targetState = selectedTab,
              animationSpec = tween(durationMillis = 220),
              label = "tab_crossfade",
            ) { tab ->
              when (tab) {
                SonoraTab.EXPLORE ->
                  ExploreScreen(
                    exploreState = exploreState,
                    playerState = playerState,
                    onSelectGenre = viewModel::selectGenre,
                    onRetryExplore = viewModel::retryExplore,
                    onPlayTrack = viewModel::playTrack,
                    onAddToQueue = viewModel::addToQueue,
                    downloads = downloads,
                    onDownloadTrack = viewModel::downloadTrack,
                    library = library,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
                    onCreatePlaylistWithTrack = viewModel::createPlaylistWithTrack,
                    onOpenSearch = { selectedTab = SonoraTab.SEARCH },
                    bottomContentPadding = contentPadding,
                  )
                SonoraTab.SEARCH ->
                  SearchScreen(
                    searchState = searchState,
                    playerState = playerState,
                    onQueryChange = viewModel::updateSearchQuery,
                    onSubmitSearch = viewModel::submitSearch,
                    onClearSearch = viewModel::clearSearch,
                    onClearSessionQueries = viewModel::clearSessionQueries,
                    onPlayTrack = viewModel::playTrack,
                    onAddToQueue = viewModel::addToQueue,
                    downloads = downloads,
                    onDownloadTrack = viewModel::downloadTrack,
                    library = library,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
                    onCreatePlaylistWithTrack = viewModel::createPlaylistWithTrack,
                    bottomContentPadding = contentPadding,
                  )
                SonoraTab.LIBRARY ->
                  LibraryScreen(
                    library = library,
                    playerState = playerState,
                    onPlayTrack = viewModel::playTrack,
                    onAddToQueue = viewModel::addToQueue,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onCreatePlaylist = viewModel::createPlaylist,
                    onRenamePlaylist = viewModel::renamePlaylist,
                    onDeletePlaylist = viewModel::deletePlaylist,
                    onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
                    onCreatePlaylistWithTrack = viewModel::createPlaylistWithTrack,
                    onRemoveTrackFromPlaylist = viewModel::removeTrackFromPlaylist,
                    downloads = downloads,
                    onDownloadTrack = viewModel::downloadTrack,
                    history = history,
                    onClearHistory = viewModel::clearHistory,
                    onSetHistoryEnabled = viewModel::setHistoryEnabled,
                    bottomContentPadding = contentPadding,
                  )
                SonoraTab.CACHE ->
                  CacheScreen(
                    cachedEntries = cachedEntries,
                    playerState = playerState,
                    onPlayTrack = viewModel::playTrack,
                    onRemoveEntry = viewModel::removeCachedTrack,
                    onClearAllCache = viewModel::clearAllCache,
                    downloads = downloads,
                    onCancelDownload = viewModel::cancelDownload,
                    onRetryDownload = viewModel::retryDownload,
                    onRemoveDownload = viewModel::removeDownload,
                    onDownloadQueue = { viewModel.downloadTracks(playerState.queue) },
                    bottomContentPadding = contentPadding,
                  )
                SonoraTab.SETTINGS ->
                  SettingsScreen(
                    settings = settings,
                    eqState = eqState,
                    onSelectTheme = viewModel::setThemeMode,
                    onSelectAudioQuality = viewModel::setAudioQuality,
                    onEqEnabled = viewModel::setEqEnabled,
                    onEqPreset = viewModel::setEqPreset,
                    onEqBandGain = viewModel::setEqBandGain,
                    onCrossfadeSeconds = viewModel::setCrossfadeSeconds,
                    onDownloadsWifiOnly = viewModel::setDownloadsWifiOnly,
                    onHistoryEnabled = viewModel::setHistoryEnabled,
                    bottomContentPadding = contentPadding,
                  )
              }
            }
          }
        }
      }

      PersistentYouTubeStageHost(
        playerEngine = viewModel.playerEngine,
        state = playerState,
        onCollapse = { viewModel.setPlayerExpanded(false) },
        onTogglePlayPause = viewModel::togglePlayPause,
        onSeekTo = viewModel::seekTo,
        onSkipNext = viewModel::skipNext,
        onSkipPrevious = viewModel::skipPrevious,
        onToggleShuffle = viewModel::toggleShuffle,
        onCycleRepeat = viewModel::cycleRepeatMode,
        onVideoModeChanged = viewModel::setVideoMode,
        onSelectQueueIndex = viewModel::playQueueIndex,
        onRemoveQueueIndex = viewModel::removeFromQueue,
        lyricsState = lyricsState,
        onRetryLyrics = viewModel::retryLyrics,
        onLyricsRequested = viewModel::ensureLyricsLoaded,
        tint = artworkTint,
      )
    }
  }
}
