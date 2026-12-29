package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.lyrics.currentLyricIndex
import com.example.data.lyrics.sungCharCount
import com.example.ui.LyricsUiState

/**
 * Synced lyrics inside the tinted glass of the expanded player. The active
 * line lights up with the artwork tint and the list follows it; tapping a
 * line seeks there. Plain (unsynced) lyrics scroll manually. Loading,
 * not-found and error states stay inside the panel and never break the
 * player around it.
 */
@Composable
fun LyricsPanel(
  state: LyricsUiState,
  positionSeconds: Long,
  isPlaying: Boolean = true,
  tint: Color?,
  onSeekTo: (Long) -> Unit,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    when (state) {
      is LyricsUiState.Idle, is LyricsUiState.Loading -> {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          CircularProgressIndicator(color = tint ?: MaterialTheme.colorScheme.primary)
          Text(
            text = "Buscando la letra…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      is LyricsUiState.NotFound -> {
        Text(
          text = "Sin letra para esta pista",
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.padding(horizontal = 24.dp),
        )
      }
      is LyricsUiState.Error -> {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "No se pudo cargar la letra",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          LiquidGlassTextButton(label = "Reintentar", onClick = onRetry)
        }
      }
      is LyricsUiState.Ready -> {
        val doc = state.doc
        if (doc.instrumental) {
          Text(
            text = "Pista instrumental",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          val listState = rememberLazyListState()
          // The engine reports whole seconds; while this panel is open and
          // playing, ease between ticks with the frame clock so the word
          // highlight moves smoothly. Costs nothing once the panel closes.
          var smoothPositionMs by remember { mutableLongStateOf(positionSeconds * 1000L) }
          LaunchedEffect(positionSeconds, isPlaying) {
            val baseMs = positionSeconds * 1000L
            smoothPositionMs = baseMs
            if (isPlaying && doc.synced) {
              var startFrameMs = -1L
              while (true) {
                withFrameMillis { frameMs ->
                  if (startFrameMs < 0L) startFrameMs = frameMs
                  smoothPositionMs = baseMs + (frameMs - startFrameMs).coerceAtMost(1_100L)
                }
              }
            }
          }
          val activeIndex =
            if (doc.synced) currentLyricIndex(doc.lines, smoothPositionMs) else -1
          // Follow the active line, but never fight the user's finger:
          // while they scroll, auto-scroll waits for the next line change.
          LaunchedEffect(activeIndex) {
            if (activeIndex >= 0 && !listState.isScrollInProgress) {
              listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
            }
          }
          LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 72.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
          ) {
            itemsIndexed(doc.lines) { index, line ->
              val isActive = index == activeIndex
              val alpha by
                animateFloatAsState(
                  targetValue = if (!doc.synced || isActive) 1f else 0.45f,
                  animationSpec = spring(),
                  label = "lyric_alpha",
                )
              val color by
                animateColorAsState(
                  targetValue =
                    if (isActive) tint ?: MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                  animationSpec = spring(),
                  label = "lyric_color",
                )
              val displayText =
                if (isActive && line.text.isNotBlank()) {
                  val lineEndMs =
                    doc.lines.getOrNull(index + 1)?.timeMs ?: Long.MAX_VALUE
                  val sung = sungCharCount(line, lineEndMs, smoothPositionMs)
                  buildAnnotatedString {
                    withStyle(
                      SpanStyle(color = tint ?: MaterialTheme.colorScheme.primary)
                    ) {
                      append(line.text.substring(0, sung))
                    }
                    withStyle(
                      SpanStyle(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                      )
                    ) {
                      append(line.text.substring(sung))
                    }
                  }
                } else {
                  buildAnnotatedString { append(line.text.ifBlank { "♪" }) }
                }
              Text(
                text = displayText,
                style =
                  if (isActive) MaterialTheme.typography.headlineSmall
                  else MaterialTheme.typography.titleMedium,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                color = color,
                textAlign = TextAlign.Center,
                modifier =
                  Modifier.fillMaxWidth()
                    .graphicsLayer { this.alpha = alpha }
                    .then(
                      if (doc.synced) {
                        Modifier.clickable { onSeekTo(line.timeMs / 1000L) }
                      } else {
                        Modifier
                      }
                    )
                    .padding(vertical = 2.dp),
              )
            }
          }
        }
      }
    }
  }
}
