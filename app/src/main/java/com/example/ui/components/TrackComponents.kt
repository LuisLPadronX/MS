package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistRemove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.downloads.DownloadStatus
import com.example.data.library.LocalPlaylist
import com.example.data.model.MusicTrack

fun formatDurationSeconds(seconds: Long): String {
  if (seconds <= 0L) return "0:00"
  val hrs = seconds / 3600L
  val mins = (seconds % 3600L) / 60L
  val secs = seconds % 60L
  return if (hrs > 0L) {
    "%d:%02d:%02d".format(hrs, mins, secs)
  } else {
    "%d:%02d".format(mins, secs)
  }
}

@Composable
fun TrackRowCard(
  track: MusicTrack,
  isCurrentTrack: Boolean,
  isPlaying: Boolean,
  onPlayClick: () -> Unit,
  onAddToQueue: () -> Unit,
  modifier: Modifier = Modifier,
  downloadStatus: DownloadStatus? = null,
  onDownloadClick: () -> Unit = {},
  isFavorite: Boolean = false,
  onToggleFavorite: () -> Unit = {},
  playlists: List<LocalPlaylist> = emptyList(),
  onAddToPlaylist: (String) -> Unit = {},
  onCreatePlaylistWithTrack: (String) -> Unit = {},
  onRemoveFromPlaylist: (() -> Unit)? = null,
) {
  val context = LocalContext.current
  var menuExpanded by remember { mutableStateOf(false) }
  var playlistMenuExpanded by remember { mutableStateOf(false) }
  var showCreatePlaylistDialog by remember { mutableStateOf(false) }

  if (showCreatePlaylistDialog) {
    var playlistName by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showCreatePlaylistDialog = false },
      containerColor = liquidGlassMenuContainerColor(),
      title = { Text("Nueva playlist") },
      text = {
        OutlinedTextField(
          value = playlistName,
          onValueChange = { playlistName = it },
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
          modifier = Modifier.fillMaxWidth().testTag("track_create_playlist_input"),
        )
      },
      confirmButton = {
        LiquidGlassTextButton(
          label = "Crear",
          enabled = playlistName.isNotBlank(),
          onClick = {
            showCreatePlaylistDialog = false
            onCreatePlaylistWithTrack(playlistName)
          },
        )
      },
      dismissButton = {
        LiquidGlassTextButton(
          label = "Cancelar",
          onClick = { showCreatePlaylistDialog = false },
        )
      },
    )
  }

  LiquidGlassSurface(
    shape = RoundedCornerShape(18.dp),
    highlighted = isCurrentTrack,
    glassAlpha = if (isCurrentTrack) 0.62f else 0.44f,
    onClick = onPlayClick,
    modifier = modifier.fillMaxWidth().testTag("track_row_${track.videoId}"),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
      Box(
        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
      ) {
        AsyncImage(
          model = track.highResThumbnailUrl,
          contentDescription = track.title,
          contentScale = ContentScale.Crop,
          placeholder = painterResource(id = R.drawable.img_empty_vinyl),
          error = painterResource(id = R.drawable.img_empty_vinyl),
          modifier = Modifier.fillMaxSize(),
        )
        if (isCurrentTrack) {
          Box(
            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.50f)),
            contentAlignment = Alignment.Center,
          ) {
            EqualizerPulseBars(isPlaying = isPlaying)
          }
        }
      }

      Spacer(modifier = Modifier.width(12.dp))

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = track.title,
          style = MaterialTheme.typography.titleMedium,
          color =
            if (isCurrentTrack) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = track.artist,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (track.durationText.isNotBlank()) {
            Text(
              text = "  •  ${track.durationText}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
            )
          }
        }
      }

      if (downloadStatus != null) {
        Icon(
          imageVector =
            when (downloadStatus) {
              DownloadStatus.COMPLETED -> Icons.Rounded.DownloadDone
              DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> Icons.Rounded.Downloading
              else -> Icons.Rounded.Download
            },
          contentDescription =
            when (downloadStatus) {
              DownloadStatus.COMPLETED -> "Descargada"
              DownloadStatus.DOWNLOADING -> "Descargando"
              DownloadStatus.QUEUED -> "En cola de descarga"
              else -> "Descarga pendiente"
            },
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp).testTag("download_state_${track.videoId}"),
        )
        Spacer(modifier = Modifier.width(4.dp))
      }

      LiquidGlassIconButton(
        onClick = onToggleFavorite,
        icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        contentDescription =
          if (isFavorite) "Quitar de favoritos" else "Añadir a favoritos",
        tint =
          if (isFavorite) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.onSurfaceVariant,
        highlighted = isFavorite,
        size = 44.dp,
        modifier = Modifier.testTag("favorite_toggle_${track.videoId}"),
      )

      LiquidGlassIconButton(
        onClick = onAddToQueue,
        icon = Icons.AutoMirrored.Rounded.QueueMusic,
        contentDescription = "Agregar a la cola",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        size = 44.dp,
        modifier = Modifier.testTag("queue_add_${track.videoId}"),
      )

      Box {
        LiquidGlassIconButton(
          onClick = { menuExpanded = true },
          icon = Icons.Rounded.MoreVert,
          contentDescription = "Más opciones",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          size = 44.dp,
        )
        DropdownMenu(
          expanded = menuExpanded,
          onDismissRequest = { menuExpanded = false },
          containerColor = liquidGlassMenuContainerColor(),
          shadowElevation = 12.dp,
        ) {
          DropdownMenuItem(
            text = { Text("Reproducir ahora") },
            leadingIcon = { Icon(Icons.Rounded.PlayArrow, contentDescription = null) },
            onClick = {
              menuExpanded = false
              onPlayClick()
            },
          )
          DropdownMenuItem(
            text = { Text("Agregar a la cola") },
            leadingIcon = {
              Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null)
            },
            onClick = {
              menuExpanded = false
              onAddToQueue()
            },
          )
          DropdownMenuItem(
            text = {
              Text(
                when (downloadStatus) {
                  DownloadStatus.COMPLETED -> "Descargada sin conexión"
                  DownloadStatus.DOWNLOADING -> "Descargando…"
                  DownloadStatus.QUEUED -> "En cola de descarga"
                  else -> "Descargar sin conexión"
                }
              )
            },
            leadingIcon = {
              Icon(
                if (downloadStatus == DownloadStatus.COMPLETED) Icons.Rounded.DownloadDone
                else Icons.Rounded.Download,
                contentDescription = null,
              )
            },
            onClick = {
              menuExpanded = false
              onDownloadClick()
            },
          )
          DropdownMenuItem(
            text = {
              Text(if (isFavorite) "Quitar de favoritos" else "Añadir a favoritos")
            },
            leadingIcon = {
              Icon(
                if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = null,
              )
            },
            onClick = {
              menuExpanded = false
              onToggleFavorite()
            },
          )
          DropdownMenuItem(
            text = { Text("Añadir a playlist") },
            leadingIcon = {
              Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null)
            },
            onClick = {
              menuExpanded = false
              playlistMenuExpanded = true
            },
          )
          if (onRemoveFromPlaylist != null) {
            DropdownMenuItem(
              text = { Text("Quitar de esta playlist") },
              leadingIcon = {
                Icon(Icons.Rounded.PlaylistRemove, contentDescription = null)
              },
              onClick = {
                menuExpanded = false
                onRemoveFromPlaylist()
              },
            )
          }
          DropdownMenuItem(
            text = { Text("Abrir en YouTube") },
            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null) },
            onClick = {
              menuExpanded = false
              val intent =
                Intent(
                  Intent.ACTION_VIEW,
                  Uri.parse("https://www.youtube.com/watch?v=${track.videoId}"),
                )
              runCatching { context.startActivity(intent) }
            },
          )
        }
        DropdownMenu(
          expanded = playlistMenuExpanded,
          onDismissRequest = { playlistMenuExpanded = false },
          containerColor = liquidGlassMenuContainerColor(),
          shadowElevation = 12.dp,
        ) {
          playlists.forEach { playlist ->
            val alreadyIn = playlist.tracks.any { it.videoId == track.videoId }
            DropdownMenuItem(
              text = {
                Text(
                  if (alreadyIn) "${playlist.name} ✓" else playlist.name,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              },
              leadingIcon = {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null)
              },
              onClick = {
                playlistMenuExpanded = false
                onAddToPlaylist(playlist.id)
              },
            )
          }
          DropdownMenuItem(
            text = { Text("Nueva playlist…") },
            leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
            onClick = {
              playlistMenuExpanded = false
              showCreatePlaylistDialog = true
            },
          )
        }
      }
    }
  }
}

@Composable
fun EqualizerPulseBars(isPlaying: Boolean, modifier: Modifier = Modifier) {
  if (!isPlaying) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(3.dp),
      verticalAlignment = Alignment.Bottom,
      modifier = modifier.height(18.dp),
    ) {
      repeat(3) {
        Box(
          modifier =
            Modifier.width(4.dp)
              .height(7.dp)
              .clip(RoundedCornerShape(2.dp))
              .background(MaterialTheme.colorScheme.primary)
        )
      }
    }
    return
  }

  val transition = rememberInfiniteTransition(label = "eq")
  val b1 by
    transition.animateFloat(
      initialValue = 0.3f,
      targetValue = 1.0f,
      animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse),
      label = "b1",
    )
  val b2 by
    transition.animateFloat(
      initialValue = 0.9f,
      targetValue = 0.25f,
      animationSpec = infiniteRepeatable(tween(340), RepeatMode.Reverse),
      label = "b2",
    )
  val b3 by
    transition.animateFloat(
      initialValue = 0.45f,
      targetValue = 0.95f,
      animationSpec = infiniteRepeatable(tween(490), RepeatMode.Reverse),
      label = "b3",
    )

  Row(
    horizontalArrangement = Arrangement.spacedBy(3.dp),
    verticalAlignment = Alignment.Bottom,
    modifier = modifier.height(18.dp),
  ) {
    listOf(b1, b2, b3).forEach { frac ->
      Box(
        modifier =
          Modifier.width(4.dp)
            .height((18f * frac).dp)
            .clip(RoundedCornerShape(2.dp))
            .background(MaterialTheme.colorScheme.primary)
      )
    }
  }
}
