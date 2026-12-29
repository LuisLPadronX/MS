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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.OfflineBolt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.cache.AudioCacheManager
import com.example.data.cache.CachedTrackEntry
import com.example.data.downloads.DownloadEntry
import com.example.data.downloads.DownloadStatus
import com.example.data.model.MusicTrack
import com.example.ui.PlayerUiState
import com.example.ui.components.EqualizerPulseBars
import com.example.ui.components.LiquidGlassButton
import com.example.ui.components.LiquidGlassIconButton
import com.example.ui.components.LiquidGlassSurface
import com.example.ui.components.LiquidGlassTextButton

@Composable
fun CacheScreen(
  cachedEntries: List<CachedTrackEntry>,
  playerState: PlayerUiState,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onRemoveEntry: (String) -> Unit,
  onClearAllCache: () -> Unit,
  bottomContentPadding: PaddingValues,
  downloads: List<DownloadEntry> = emptyList(),
  onCancelDownload: (String) -> Unit = {},
  onRetryDownload: (String) -> Unit = {},
  onRemoveDownload: (String) -> Unit = {},
  onDownloadQueue: () -> Unit = {},
) {
  val cacheTracks = cachedEntries.map { it.track }
  val totalMb = cachedEntries.sumOf { it.fileSizeBytes } / (1024.0 * 1024.0)
  val downloadedTracks =
    downloads.filter { it.status == DownloadStatus.COMPLETED }.map { it.track }
  val downloadsMb =
    downloads.filter { it.status == DownloadStatus.COMPLETED }.sumOf { it.fileSizeBytes } /
      (1024.0 * 1024.0)

  LazyColumn(
    contentPadding =
      PaddingValues(
        start = 20.dp,
        end = 20.dp,
        top = 12.dp,
        bottom = bottomContentPadding.calculateBottomPadding() + 28.dp,
      ),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    modifier = Modifier.fillMaxSize().testTag("cache_list"),
  ) {
    item {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "SIN CONEXIÓN",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = "Descargas y caché",
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground,
          )
        }
        if (cachedEntries.isNotEmpty()) {
          LiquidGlassTextButton(
            label = "Vaciar",
            onClick = onClearAllCache,
            modifier = Modifier.testTag("clear_cache_button"),
          )
        }
      }
    }

    item {
      LiquidGlassSurface(
        shape = RoundedCornerShape(22.dp),
        highlighted = true,
        glassAlpha = 0.50f,
        modifier = Modifier.fillMaxWidth().testTag("downloads_summary"),
      ) {
        Column(modifier = Modifier.padding(16.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Rounded.Download,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text =
                if (downloadedTracks.isEmpty()) "Sin descargas todavía"
                else "${downloadedTracks.size} descargadas • ${"%.1f".format(downloadsMb)} MB",
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.onSurface,
              fontWeight = FontWeight.SemiBold,
            )
          }
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text =
              "Descarga pistas desde su menú para escucharlas sin conexión. " +
                "Quedan en el almacenamiento privado de la app y no se borran con la caché.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.height(12.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (downloadedTracks.isNotEmpty()) {
              LiquidGlassButton(
                label = "Reproducir descargas",
                leadingIcon = Icons.Rounded.PlayArrow,
                prominent = true,
                onClick = { onPlayTrack(downloadedTracks.first(), downloadedTracks) },
                modifier = Modifier.testTag("play_all_downloads_button"),
              )
            }
            if (playerState.queue.isNotEmpty()) {
              LiquidGlassButton(
                label = "Descargar cola",
                leadingIcon = Icons.Rounded.Download,
                onClick = onDownloadQueue,
                modifier = Modifier.testTag("download_queue_button"),
              )
            }
          }
        }
      }
    }

    items(downloads, key = { "dl_${it.track.videoId}" }) { entry ->
      val track = entry.track
      val isCurrent = playerState.currentTrack?.videoId == track.videoId
      LiquidGlassSurface(
        shape = RoundedCornerShape(18.dp),
        highlighted = isCurrent,
        glassAlpha = if (isCurrent) 0.62f else 0.44f,
        onClick = {
          if (entry.status == DownloadStatus.COMPLETED) {
            onPlayTrack(track, downloadedTracks.ifEmpty { listOf(track) })
          }
        },
        modifier = Modifier.fillMaxWidth().testTag("download_row_${track.videoId}"),
      ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
              modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)),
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
              if (isCurrent) EqualizerPulseBars(isPlaying = playerState.isPlaying)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium,
                color =
                  if (isCurrent) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(modifier = Modifier.height(2.dp))
              Text(
                text = downloadStatusText(entry),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
            }
            when (entry.status) {
              DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED,
              DownloadStatus.WAITING_FOR_WIFI ->
                LiquidGlassIconButton(
                  onClick = { onCancelDownload(track.videoId) },
                  icon = Icons.Rounded.Close,
                  contentDescription = "Cancelar descarga",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  size = 44.dp,
                )
              DownloadStatus.FAILED, DownloadStatus.CANCELLED ->
                LiquidGlassIconButton(
                  onClick = { onRetryDownload(track.videoId) },
                  icon = Icons.Rounded.Refresh,
                  contentDescription = "Reintentar descarga",
                  tint = MaterialTheme.colorScheme.primary,
                  size = 44.dp,
                )
              DownloadStatus.COMPLETED -> Unit
            }
            LiquidGlassIconButton(
              onClick = { onRemoveDownload(track.videoId) },
              icon = Icons.Rounded.DeleteOutline,
              contentDescription = "Eliminar descarga",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              size = 44.dp,
            )
          }
          if (entry.status == DownloadStatus.DOWNLOADING) {
            Spacer(modifier = Modifier.height(8.dp))
            val progress = entry.progress
            if (progress != null) {
              LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
              )
            } else {
              LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
              )
            }
          }
        }
      }
    }

    item {
      LiquidGlassSurface(
        shape = RoundedCornerShape(22.dp),
        highlighted = true,
        glassAlpha = 0.50f,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Rounded.OfflineBolt,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text =
                if (cachedEntries.isEmpty()) "Caché inteligente activa"
                else "${cachedEntries.size} pistas listas • ${"%.1f".format(totalMb)} MB",
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.onSurface,
              fontWeight = FontWeight.SemiBold,
            )
          }
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text =
              "Las canciones reproducidas ${AudioCacheManager.AUTO_CACHE_THRESHOLD} o más veces se almacenan automáticamente aquí para reproducirse al instante y sin conexión.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (cachedEntries.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            LiquidGlassButton(
              label = "Reproducir caché",
              leadingIcon = Icons.Rounded.PlayArrow,
              prominent = true,
              onClick = {
                val first = cacheTracks.firstOrNull() ?: return@LiquidGlassButton
                onPlayTrack(first, cacheTracks)
              },
              modifier = Modifier.testTag("play_all_cache_button"),
            )
          }
        }
      }
    }

    if (cachedEntries.isEmpty()) {
      item {
        LiquidGlassSurface(
          shape = RoundedCornerShape(22.dp),
          modifier = Modifier.fillMaxWidth().testTag("cache_empty_card"),
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(28.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.OfflineBolt,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(40.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
              text = "Tu lista de caché está vacía",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text =
                "Escucha cualquier canción al menos ${AudioCacheManager.AUTO_CACHE_THRESHOLD} veces y aparecerá aquí para reproducirla sin internet.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    } else {
      items(cachedEntries, key = { it.track.videoId }) { entry ->
        val track = entry.track
        val isCurrent = playerState.currentTrack?.videoId == track.videoId
        val sizeMb = entry.fileSizeBytes / (1024.0 * 1024.0)

        LiquidGlassSurface(
          shape = RoundedCornerShape(18.dp),
          highlighted = isCurrent,
          glassAlpha = if (isCurrent) 0.62f else 0.44f,
          onClick = { onPlayTrack(track, cacheTracks) },
          modifier = Modifier.fillMaxWidth().testTag("cache_row_${track.videoId}"),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
          ) {
            Box(
              modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)),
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
              if (isCurrent) {
                EqualizerPulseBars(isPlaying = playerState.isPlaying)
              }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium,
                color =
                  if (isCurrent) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(modifier = Modifier.height(2.dp))
              Text(
                text = "${track.artist}  •  ${entry.playCount}x  •  ${"%.1f".format(sizeMb)} MB",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            LiquidGlassIconButton(
              onClick = { onRemoveEntry(track.videoId) },
              icon = Icons.Rounded.DeleteOutline,
              contentDescription = "Quitar de caché",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              size = 44.dp,
            )
          }
        }
      }
    }
  }
}


private fun downloadStatusText(entry: DownloadEntry): String {
  val sizeMb = entry.fileSizeBytes / (1024.0 * 1024.0)
  return when (entry.status) {
    DownloadStatus.COMPLETED -> "${entry.track.artist}  •  Descargada  •  ${"%.1f".format(sizeMb)} MB"
    DownloadStatus.DOWNLOADING -> {
      val pct = entry.progress?.let { " ${"%.0f".format(it * 100)}%" } ?: ""
      "${entry.track.artist}  •  Descargando$pct"
    }
    DownloadStatus.QUEUED -> "${entry.track.artist}  •  En cola de descarga"
    DownloadStatus.WAITING_FOR_WIFI -> entry.error ?: "Esperando Wi-Fi"
    DownloadStatus.FAILED -> entry.error ?: "Descarga fallida"
    DownloadStatus.CANCELLED -> "${entry.track.artist}  •  Descarga cancelada"
  }
}
