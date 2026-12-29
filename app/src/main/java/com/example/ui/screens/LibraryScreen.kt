package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.downloads.DownloadEntry
import com.example.data.history.HistoryEntry
import com.example.data.history.HistoryState
import com.example.data.library.LibraryState
import com.example.data.library.LocalPlaylist
import com.example.data.model.MusicTrack
import com.example.ui.PlayerUiState
import com.example.ui.components.LiquidGlassButton
import com.example.ui.components.LiquidGlassChip
import com.example.ui.components.LiquidGlassIconButton
import com.example.ui.components.LiquidGlassSurface
import com.example.ui.components.LiquidGlassTextButton
import com.example.ui.components.TrackRowCard
import com.example.ui.components.liquidGlassMenuContainerColor

/**
 * Local library: favorites and user playlists, stored only on this device.
 * Playing a list hands the whole list to the service queue, so shuffle,
 * repeat, downloads and the overlap crossfade behave exactly as elsewhere.
 */
@Composable
fun LibraryScreen(
  library: LibraryState,
  playerState: PlayerUiState,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onAddToQueue: (MusicTrack) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onCreatePlaylist: (String) -> Unit,
  onRenamePlaylist: (String, String) -> Unit,
  onDeletePlaylist: (String) -> Unit,
  onAddTrackToPlaylist: (MusicTrack, String) -> Unit,
  onCreatePlaylistWithTrack: (MusicTrack, String) -> Unit,
  onRemoveTrackFromPlaylist: (String, String) -> Unit,
  downloads: List<DownloadEntry> = emptyList(),
  onDownloadTrack: (MusicTrack) -> Unit = {},
  history: HistoryState = HistoryState(),
  onClearHistory: () -> Unit = {},
  onSetHistoryEnabled: (Boolean) -> Unit = {},
  bottomContentPadding: PaddingValues,
) {
  var showCreateDialog by remember { mutableStateOf(false) }
  var renameTarget by remember { mutableStateOf<LocalPlaylist?>(null) }
  var deleteTarget by remember { mutableStateOf<LocalPlaylist?>(null) }
  var expandedPlaylistId by remember { mutableStateOf<String?>(null) }
  var showClearHistoryDialog by remember { mutableStateOf(false) }

  if (showCreateDialog) {
    PlaylistNameDialog(
      title = "Nueva playlist",
      initialName = "",
      confirmLabel = "Crear",
      onDismiss = { showCreateDialog = false },
      onConfirm = { name ->
        showCreateDialog = false
        onCreatePlaylist(name)
      },
    )
  }
  renameTarget?.let { playlist ->
    PlaylistNameDialog(
      title = "Renombrar playlist",
      initialName = playlist.name,
      confirmLabel = "Guardar",
      onDismiss = { renameTarget = null },
      onConfirm = { name ->
        renameTarget = null
        onRenamePlaylist(playlist.id, name)
      },
    )
  }
  deleteTarget?.let { playlist ->
    AlertDialog(
      onDismissRequest = { deleteTarget = null },
      containerColor = liquidGlassMenuContainerColor(),
      title = { Text("Eliminar playlist") },
      text = {
        Text(
          "«${playlist.name}» se eliminará de este dispositivo. " +
            "Las pistas y las descargas no se borran."
        )
      },
      confirmButton = {
        LiquidGlassTextButton(
          label = "Eliminar",
          onClick = {
            deleteTarget = null
            if (expandedPlaylistId == playlist.id) expandedPlaylistId = null
            onDeletePlaylist(playlist.id)
          },
        )
      },
      dismissButton = {
        LiquidGlassTextButton(label = "Cancelar", onClick = { deleteTarget = null })
      },
    )
  }

  if (showClearHistoryDialog) {
    AlertDialog(
      onDismissRequest = { showClearHistoryDialog = false },
      containerColor = liquidGlassMenuContainerColor(),
      title = { Text("Borrar historial") },
      text = {
        Text(
          "Se borrarán Recientes y Más escuchadas de este dispositivo. " +
            "Favoritos, playlists y descargas no se tocan."
        )
      },
      confirmButton = {
        LiquidGlassTextButton(
          label = "Borrar",
          onClick = {
            showClearHistoryDialog = false
            onClearHistory()
          },
        )
      },
      dismissButton = {
        LiquidGlassTextButton(label = "Cancelar", onClick = { showClearHistoryDialog = false })
      },
    )
  }

  LazyColumn(
    contentPadding =
      PaddingValues(
        top = 12.dp,
        bottom = bottomContentPadding.calculateBottomPadding() + 24.dp,
      ),
    verticalArrangement = Arrangement.spacedBy(14.dp),
    modifier = Modifier.fillMaxSize().testTag("library_screen"),
  ) {
    item {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "SOLO EN ESTE DISPOSITIVO",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = "Biblioteca",
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground,
          )
        }
        LiquidGlassButton(
          label = "Nueva",
          leadingIcon = Icons.Rounded.Add,
          prominent = true,
          onClick = { showCreateDialog = true },
          modifier = Modifier.testTag("library_create_playlist"),
        )
      }
    }

    item {
      LibrarySectionHeader(
        title = "Favoritos",
        subtitle =
          when (library.favorites.size) {
            0 -> "Sin favoritos todavía"
            1 -> "1 pista"
            else -> "${library.favorites.size} pistas"
          },
        playEnabled = library.favorites.isNotEmpty(),
        onPlayAll = {
          library.favorites.firstOrNull()?.let { onPlayTrack(it, library.favorites) }
        },
      )
    }

    if (library.favorites.isEmpty()) {
      item {
        LibraryEmptyState(
          title = "Marca una pista con el corazón",
          body =
            "Toca el corazón en cualquier fila o usa «Añadir a favoritos» " +
              "en su menú. Quedará guardada aquí, solo en tu teléfono.",
        )
      }
    } else {
      items(library.favorites, key = { "fav_${it.videoId}" }) { track ->
        TrackRowCard(
          track = track,
          isCurrentTrack = playerState.currentTrack?.videoId == track.videoId,
          isPlaying = playerState.isPlaying,
          onPlayClick = { onPlayTrack(track, library.favorites) },
          onAddToQueue = { onAddToQueue(track) },
          downloadStatus = downloads.firstOrNull { it.track.videoId == track.videoId }?.status,
          onDownloadClick = { onDownloadTrack(track) },
          isFavorite = true,
          onToggleFavorite = { onToggleFavorite(track) },
          playlists = library.playlists,
          onAddToPlaylist = { playlistId -> onAddTrackToPlaylist(track, playlistId) },
          onCreatePlaylistWithTrack = { name -> onCreatePlaylistWithTrack(track, name) },
          modifier = Modifier.padding(horizontal = 20.dp),
        )
      }
    }


    item {
      LibrarySectionHeader(
        title = "Recientes",
        subtitle =
          when {
            !history.recordingEnabled -> "Registro pausado"
            history.entries.isEmpty() -> "Sin reproducciones todavía"
            history.entries.size == 1 -> "1 pista"
            else -> "${history.entries.size} pistas"
          },
        playEnabled = history.entries.isNotEmpty(),
        onPlayAll = {
          val recent = history.recentTracks()
          recent.firstOrNull()?.let { onPlayTrack(it, recent) }
        },
        icon = Icons.Rounded.History,
      )
    }

    item {
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
      ) {
        LiquidGlassChip(
          label = "Registrar",
          selected = history.recordingEnabled,
          onClick = { onSetHistoryEnabled(true) },
        )
        LiquidGlassChip(
          label = "Pausado",
          selected = !history.recordingEnabled,
          onClick = { onSetHistoryEnabled(false) },
        )
        if (history.entries.isNotEmpty()) {
          LiquidGlassChip(
            label = "Borrar historial",
            selected = false,
            onClick = { showClearHistoryDialog = true },
          )
        }
      }
    }

    if (history.entries.isEmpty()) {
      item {
        LibraryEmptyState(
          title =
            if (history.recordingEnabled) "Lo que suene aparecerá aquí"
            else "Historial en pausa",
          body =
            if (history.recordingEnabled) {
              "Cada pista que suene de verdad se guarda en Recientes, " +
                "solo en tu teléfono y sin salir de él."
            } else {
              "Mientras esté pausado no se registra ninguna reproducción. " +
                "Activa «Registrar» cuando quieras retomarlo."
            },
        )
      }
    } else {
      items(history.entries.take(RECENT_SHOWN_LIMIT), key = { "recent_${it.track.videoId}" }) { entry ->
        HistoryTrackRow(
          entry = entry,
          caption = historyCaption(entry),
          library = library,
          playerState = playerState,
          downloads = downloads,
          onPlayClick = { onPlayTrack(entry.track, history.recentTracks()) },
          onAddToQueue = { onAddToQueue(entry.track) },
          onDownloadTrack = onDownloadTrack,
          onToggleFavorite = onToggleFavorite,
          onAddTrackToPlaylist = onAddTrackToPlaylist,
          onCreatePlaylistWithTrack = onCreatePlaylistWithTrack,
        )
      }
    }

    if (history.entries.isNotEmpty()) {
      item {
        LibrarySectionHeader(
          title = "Más escuchadas",
          subtitle = "Por reproducciones confirmadas",
          playEnabled = true,
          onPlayAll = {
            val top = history.mostPlayed().map { it.track }
            top.firstOrNull()?.let { onPlayTrack(it, top) }
          },
          icon = Icons.Rounded.TrendingUp,
        )
      }

      items(history.mostPlayed(MOST_PLAYED_SHOWN_LIMIT), key = { "top_${it.track.videoId}" }) { entry ->
        HistoryTrackRow(
          entry = entry,
          caption =
            if (entry.playCount == 1) "1 reproducción"
            else "${entry.playCount} reproducciones",
          library = library,
          playerState = playerState,
          downloads = downloads,
          onPlayClick = {
            onPlayTrack(entry.track, history.mostPlayed().map { it.track })
          },
          onAddToQueue = { onAddToQueue(entry.track) },
          onDownloadTrack = onDownloadTrack,
          onToggleFavorite = onToggleFavorite,
          onAddTrackToPlaylist = onAddTrackToPlaylist,
          onCreatePlaylistWithTrack = onCreatePlaylistWithTrack,
        )
      }
    }

    item {
      LibrarySectionHeader(
        title = "Playlists",
        subtitle =
          when (library.playlists.size) {
            0 -> "Sin playlists todavía"
            1 -> "1 playlist local"
            else -> "${library.playlists.size} playlists locales"
          },
        playEnabled = false,
        onPlayAll = {},
      )
    }

    if (library.playlists.isEmpty()) {
      item {
        LibraryEmptyState(
          title = "Crea tu primera playlist",
          body =
            "Usa «Nueva» o el menú de cualquier pista: «Añadir a playlist». " +
              "Sin cuenta y sin sincronización; vive solo en este dispositivo.",
        )
      }
    } else {
      items(library.playlists, key = { "playlist_${it.id}" }) { playlist ->
        val expanded = expandedPlaylistId == playlist.id
        Column(
          verticalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.padding(horizontal = 20.dp),
        ) {
          LiquidGlassSurface(
            shape = RoundedCornerShape(20.dp),
            highlighted = expanded,
            glassAlpha = if (expanded) 0.62f else 0.44f,
            onClick = { expandedPlaylistId = if (expanded) null else playlist.id },
            modifier = Modifier.fillMaxWidth().testTag("playlist_card_${playlist.id}"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
              )
              Spacer(modifier = Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = playlist.name,
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text =
                    when (playlist.tracks.size) {
                      0 -> "Vacía"
                      1 -> "1 pista"
                      else -> "${playlist.tracks.size} pistas"
                    },
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                )
              }
              LiquidGlassIconButton(
                onClick = {
                  playlist.tracks.firstOrNull()?.let { onPlayTrack(it, playlist.tracks) }
                },
                icon = Icons.Rounded.PlayArrow,
                contentDescription = "Reproducir ${playlist.name}",
                tint = MaterialTheme.colorScheme.primary,
                size = 44.dp,
                enabled = playlist.tracks.isNotEmpty(),
                modifier = Modifier.testTag("playlist_play_${playlist.id}"),
              )
              LiquidGlassIconButton(
                onClick = { renameTarget = playlist },
                icon = Icons.Rounded.Edit,
                contentDescription = "Renombrar ${playlist.name}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                size = 44.dp,
              )
              LiquidGlassIconButton(
                onClick = { deleteTarget = playlist },
                icon = Icons.Rounded.Delete,
                contentDescription = "Eliminar ${playlist.name}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                size = 44.dp,
              )
              Icon(
                imageVector =
                  if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Contraer" else "Expandir",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          if (expanded) {
            if (playlist.tracks.isEmpty()) {
              LibraryEmptyState(
                title = "Playlist vacía",
                body = "Añade pistas desde Explorar o Buscar con «Añadir a playlist».",
                horizontalPadding = 0.dp,
              )
            } else {
              playlist.tracks.forEach { track ->
                TrackRowCard(
                  track = track,
                  isCurrentTrack = playerState.currentTrack?.videoId == track.videoId,
                  isPlaying = playerState.isPlaying,
                  onPlayClick = { onPlayTrack(track, playlist.tracks) },
                  onAddToQueue = { onAddToQueue(track) },
                  downloadStatus =
                    downloads.firstOrNull { it.track.videoId == track.videoId }?.status,
                  onDownloadClick = { onDownloadTrack(track) },
                  isFavorite = library.isFavorite(track.videoId),
                  onToggleFavorite = { onToggleFavorite(track) },
                  playlists = library.playlists,
                  onAddToPlaylist = { playlistId -> onAddTrackToPlaylist(track, playlistId) },
                  onCreatePlaylistWithTrack = { name -> onCreatePlaylistWithTrack(track, name) },
                  onRemoveFromPlaylist = {
                    onRemoveTrackFromPlaylist(playlist.id, track.videoId)
                  },
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun LibrarySectionHeader(
  title: String,
  subtitle: String,
  playEnabled: Boolean,
  onPlayAll: () -> Unit,
  icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
  ) {
    val headerIcon = icon ?: if (title == "Favoritos") Icons.Rounded.Favorite else null
    if (headerIcon != null) {
      Icon(
        imageVector = headerIcon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
      )
      Spacer(modifier = Modifier.width(8.dp))
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (playEnabled) {
      LiquidGlassButton(
        label = "Reproducir",
        leadingIcon = Icons.Rounded.PlayArrow,
        onClick = onPlayAll,
      )
    }
  }
}

@Composable
private fun LibraryEmptyState(
  title: String,
  body: String,
  horizontalPadding: androidx.compose.ui.unit.Dp = 20.dp,
) {
  LiquidGlassSurface(
    shape = RoundedCornerShape(20.dp),
    modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding),
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier.fillMaxWidth().padding(24.dp),
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = body,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun PlaylistNameDialog(
  title: String,
  initialName: String,
  confirmLabel: String,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  var name by remember(initialName) { mutableStateOf(initialName) }
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = liquidGlassMenuContainerColor(),
    title = { Text(title) },
    text = {
      Column {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          singleLine = true,
          placeholder = { Text("Nombre de la playlist") },
          shape = RoundedCornerShape(16.dp),
          colors =
            OutlinedTextFieldDefaults.colors(
              focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
              unfocusedBorderColor = Color.Transparent,
              focusedContainerColor = Color.Transparent,
              unfocusedContainerColor = Color.Transparent,
            ),
          modifier = Modifier.fillMaxWidth().testTag("playlist_name_input"),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Box {
          Text(
            text = "Se guarda solo en este dispositivo.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    },
    confirmButton = {
      LiquidGlassTextButton(
        label = confirmLabel,
        enabled = name.isNotBlank(),
        onClick = { onConfirm(name) },
      )
    },
    dismissButton = {
      LiquidGlassTextButton(label = "Cancelar", onClick = onDismiss)
    },
  )
}

private const val RECENT_SHOWN_LIMIT = 20
private const val MOST_PLAYED_SHOWN_LIMIT = 10

/** "3 reproducciones · hoy" style caption for a Recientes row. */
private fun historyCaption(entry: HistoryEntry): String {
  val plays =
    if (entry.playCount == 1) "1 reproducción" else "${entry.playCount} reproducciones"
  val whenText = relativeDayText(entry.lastPlayedAtEpochMs)
  return if (whenText.isEmpty()) plays else "$plays · $whenText"
}

private fun relativeDayText(epochMs: Long): String {
  if (epochMs <= 0L) return ""
  val elapsedMs = System.currentTimeMillis() - epochMs
  val dayMs = 24L * 60L * 60L * 1000L
  return when {
    elapsedMs < 60L * 60L * 1000L -> "hace un rato"
    elapsedMs < dayMs -> "hoy"
    elapsedMs < 2L * dayMs -> "ayer"
    elapsedMs < 7L * dayMs -> "hace ${elapsedMs / dayMs} días"
    elapsedMs < 30L * dayMs -> "hace ${elapsedMs / (7L * dayMs)} sem."
    else -> "hace tiempo"
  }
}

/** Track row with a small history caption underneath, all in glass. */
@Composable
private fun HistoryTrackRow(
  entry: HistoryEntry,
  caption: String,
  library: LibraryState,
  playerState: PlayerUiState,
  downloads: List<DownloadEntry>,
  onPlayClick: () -> Unit,
  onAddToQueue: () -> Unit,
  onDownloadTrack: (MusicTrack) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onAddTrackToPlaylist: (MusicTrack, String) -> Unit,
  onCreatePlaylistWithTrack: (MusicTrack, String) -> Unit,
) {
  val track = entry.track
  Column(modifier = Modifier.padding(horizontal = 20.dp)) {
    TrackRowCard(
      track = track,
      isCurrentTrack = playerState.currentTrack?.videoId == track.videoId,
      isPlaying = playerState.isPlaying,
      onPlayClick = onPlayClick,
      onAddToQueue = onAddToQueue,
      downloadStatus = downloads.firstOrNull { it.track.videoId == track.videoId }?.status,
      onDownloadClick = { onDownloadTrack(track) },
      isFavorite = library.isFavorite(track.videoId),
      onToggleFavorite = { onToggleFavorite(track) },
      playlists = library.playlists,
      onAddToPlaylist = { playlistId -> onAddTrackToPlaylist(track, playlistId) },
      onCreatePlaylistWithTrack = { name -> onCreatePlaylistWithTrack(track, name) },
    )
    Text(
      text = caption,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(start = 12.dp, top = 4.dp),
    )
  }
}
