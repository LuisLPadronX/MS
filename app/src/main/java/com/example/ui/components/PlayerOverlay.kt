package com.example.ui.components

import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.example.R
import com.example.data.model.MusicTrack
import com.example.player.YouTubePlayerEngine
import com.example.ui.LyricsUiState
import com.example.ui.PlayerUiState
import com.example.ui.RepeatMode
import kotlin.math.roundToInt

@Composable
fun MiniPlayerBar(
  state: PlayerUiState,
  onExpand: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onSkipNext: () -> Unit,
  modifier: Modifier = Modifier,
  onSkipPrevious: () -> Unit = {},
  tint: Color? = null,
) {
  val track = state.currentTrack ?: return
  val progress =
    if (state.durationSeconds > 0L) {
      (state.positionSeconds.toFloat() / state.durationSeconds.toFloat()).coerceIn(0f, 1f)
    } else {
      0f
    }

  // Swipe horizontally to change track: left = next, right = previous. The
  // drag detector only engages past touch slop, so a plain tap still expands
  // and the transport buttons keep their own clicks.
  val density = LocalDensity.current
  var dragX by remember(track.videoId) { mutableFloatStateOf(0f) }
  val animatedDragX by
    animateFloatAsState(
      targetValue = dragX,
      animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
      label = "mini_player_swipe",
    )
  val swipeThresholdPx = with(density) { 72.dp.toPx() }

  LiquidGlassSurface(
    shape = RoundedCornerShape(22.dp),
    highlighted = state.isPlaying,
    emphasis = GlassEmphasis.Prominent,
    glassAlpha = 0.62f,
    tint = tint,
    onClick = onExpand,
    modifier =
      modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 4.dp)
        .graphicsLayer {
          translationX = animatedDragX
          alpha = 1f - (kotlin.math.abs(animatedDragX) / (swipeThresholdPx * 3f)).coerceIn(0f, 0.25f)
        }
        .pointerInput(track.videoId) {
          detectHorizontalDragGestures(
            onDragEnd = {
              when {
                dragX <= -swipeThresholdPx -> onSkipNext()
                dragX >= swipeThresholdPx -> onSkipPrevious()
              }
              dragX = 0f
            },
            onDragCancel = { dragX = 0f },
          ) { change, dragAmount ->
            change.consume()
            dragX = (dragX + dragAmount).coerceIn(-swipeThresholdPx * 1.6f, swipeThresholdPx * 1.6f)
          }
        }
        .testTag("mini_player_bar"),
  ) {
    Column {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      ) {
        AsyncImage(
          model = track.highResThumbnailUrl,
          contentDescription = track.title,
          contentScale = ContentScale.Crop,
          placeholder = painterResource(id = R.drawable.img_empty_vinyl),
          error = painterResource(id = R.drawable.img_empty_vinyl),
          modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = track.title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = track.artist,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        LiquidGlassCircleButton(
          onClick = onTogglePlayPause,
          contentDescription = if (state.isPlaying) "Pausar" else "Reproducir",
          size = 48.dp,
          highlighted = state.isPlaying,
          modifier = Modifier.testTag("mini_play_pause"),
        ) {
          if (state.isBuffering) {
            CircularProgressIndicator(
              modifier = Modifier.size(22.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.primary,
            )
          } else {
            Icon(
              imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
        LiquidGlassIconButton(
          onClick = onSkipNext,
          icon = Icons.Rounded.SkipNext,
          contentDescription = "Siguiente",
          modifier = Modifier.testTag("mini_skip_next"),
        )
      }
      LinearProgressIndicator(
        progress = { progress },
        modifier = Modifier.fillMaxWidth().height(2.5.dp),
        color = tint ?: MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f),
      )
    }
  }
}

/**
 * Mounts ONE persistent AndroidView(WebView) in the root Box (kept >= 320x180dp) so YouTube
 * playback never resets or gets throttled, paired with the Liquid Glass overlay (the only visual engine).
 */
@Composable
fun PersistentYouTubeStageHost(
  playerEngine: YouTubePlayerEngine,
  state: PlayerUiState,
  onCollapse: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onSeekTo: (Long) -> Unit,
  onSkipNext: () -> Unit,
  onSkipPrevious: () -> Unit,
  onToggleShuffle: () -> Unit,
  onCycleRepeat: () -> Unit,
  onVideoModeChanged: (Boolean) -> Unit,
  onSelectQueueIndex: (Int) -> Unit,
  onRemoveQueueIndex: (Int) -> Unit,
  lyricsState: LyricsUiState = LyricsUiState.Idle,
  onRetryLyrics: () -> Unit = {},
  onLyricsRequested: () -> Unit = {},
  tint: Color? = null,
) {
  val context = LocalContext.current
  val density = LocalDensity.current
  var showQueueSheet by remember { mutableStateOf(false) }
  var showLyrics by remember { mutableStateOf(false) }
  // Fetch on demand: opening the panel (or changing track with it open)
  // is what sends title/artist/duration to the lyrics source.
  LaunchedEffect(showLyrics, state.currentTrack?.videoId) {
    if (showLyrics) onLyricsRequested()
  }
  var stageOffset by remember { mutableStateOf(IntOffset.Zero) }
  var stageSize by remember { mutableStateOf(IntSize.Zero) }

  val showVideoOverlay = state.isExpanded && state.currentTrack != null && state.isVideoMode
  val stageWidthDp =
    if (showVideoOverlay && stageSize.width > 0) with(density) { stageSize.width.toDp() }
    else 320.dp
  val stageHeightDp =
    if (showVideoOverlay && stageSize.height > 0) with(density) { stageSize.height.toDp() }
    else 180.dp

  // Only mount WebView when Watch DOM fallback or Video mode is active, avoiding idle GPU/rendernode overhead
  if (state.isWebStageActive) {
    Box(
      modifier =
        Modifier.zIndex(if (showVideoOverlay) 4f else 1f)
          .then(
            if (showVideoOverlay && stageSize.width > 0) {
              Modifier.offset { stageOffset }
            } else {
              Modifier
            }
          )
          .size(width = stageWidthDp, height = stageHeightDp)
          .clip(RoundedCornerShape(if (showVideoOverlay) 24.dp else 0.dp))
          .graphicsLayer { alpha = if (showVideoOverlay) 1f else 0.001f }
    ) {
      AndroidView(
        factory = {
          val wv = playerEngine.getOrCreateWebView()
          (wv.parent as? ViewGroup)?.removeView(wv)
          wv.layoutParams =
            ViewGroup.LayoutParams(
              ViewGroup.LayoutParams.MATCH_PARENT,
              ViewGroup.LayoutParams.MATCH_PARENT,
            )
          wv
        },
        update = { wv ->
          wv.allowTouchInput = showVideoOverlay
        },
        modifier = Modifier.fillMaxSize(),
      )
    }
  }

  val expandedVisible = state.isExpanded && state.currentTrack != null
  AnimatedVisibility(
    visible = expandedVisible,
    enter =
      slideInVertically(
        initialOffsetY = { it / 4 },
        animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
      ) + fadeIn(),
    exit =
      slideOutVertically(
        targetOffsetY = { it / 4 },
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
      ) + fadeOut(),
    modifier = Modifier.zIndex(2f).fillMaxSize(),
  ) {
    val track = state.currentTrack ?: return@AnimatedVisibility
    BackHandler(enabled = true) { onCollapse() }

    Box(modifier = Modifier.fillMaxSize()) {
      LiquidGlassBackdrop(artworkUrl = track.highResThumbnailUrl, tint = tint)

      Column(
        modifier =
          Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .widthIn(max = 620.dp)
            .align(Alignment.Center)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
      ) {
        // Header Bar
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
          modifier = Modifier.fillMaxWidth(),
        ) {
          LiquidGlassIconButton(
            onClick = onCollapse,
            icon = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "Minimizar reproductor",
            iconSize = 28.dp,
            modifier = Modifier.testTag("collapse_player_button"),
          )

          LiquidGlassSurface(
            shape = CircleShape,
            glassAlpha = 0.46f,
            tint = tint,
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
              Text(
                text = "MS STUDIO",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text =
                  when {
                    state.isOfflineCachePlayback -> "Reproducción de caché • Sin conexión"
                    state.isVideoMode -> "Video en streaming"
                    else -> "Audio limpio • Sin anuncios"
                  },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiquidGlassIconButton(
              onClick = {
                val intent =
                  Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://www.youtube.com/watch?v=${track.videoId}"),
                  )
                runCatching { context.startActivity(intent) }
              },
              icon = Icons.AutoMirrored.Rounded.OpenInNew,
              contentDescription = "Abrir en YouTube",
            )
            LiquidGlassIconButton(
              onClick = { showQueueSheet = true },
              icon = Icons.AutoMirrored.Rounded.QueueMusic,
              contentDescription = "Cola de reproducción",
              modifier = Modifier.testTag("open_queue_button"),
            )
          }
        }

        // Cover / Video Toggle + Visual Stage
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LiquidGlassChip(
              label = "Carátula",
              selected = !state.isVideoMode && !showLyrics,
              onClick = {
                showLyrics = false
                onVideoModeChanged(false)
              },
              leadingIcon = Icons.Rounded.MusicNote,
            )
            LiquidGlassChip(
              label = "Letra",
              selected = showLyrics && !state.isVideoMode,
              onClick = {
                showLyrics = true
                if (state.isVideoMode) onVideoModeChanged(false)
              },
              leadingIcon = Icons.Rounded.Lyrics,
            )
            LiquidGlassChip(
              label = "Video",
              selected = state.isVideoMode,
              onClick = {
                showLyrics = false
                onVideoModeChanged(true)
              },
              leadingIcon = Icons.Rounded.OndemandVideo,
            )
          }

          Spacer(modifier = Modifier.height(14.dp))

          val artScale by
            animateFloatAsState(
              targetValue = if (state.isPlaying) 1.0f else 0.94f,
              animationSpec =
                spring(
                  dampingRatio = Spring.DampingRatioMediumBouncy,
                  stiffness = Spring.StiffnessLow,
                ),
              label = "art_scale",
            )

          LiquidGlassSurface(
            shape = RoundedCornerShape(28.dp),
            glassAlpha = 0.36f,
            tint = tint,
            modifier =
              Modifier.fillMaxWidth()
                .then(
                  if (showLyrics && !state.isVideoMode) {
                    Modifier.widthIn(max = 420.dp).height(340.dp)
                  } else if (state.isVideoMode) {
                    Modifier.aspectRatio(16f / 9f).onGloballyPositioned { coords ->
                      val pos = coords.positionInRoot()
                      stageOffset = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                      stageSize = coords.size
                    }
                  } else {
                    Modifier.aspectRatio(1f)
                      .widthIn(max = 300.dp)
                      .graphicsLayer {
                        scaleX = artScale
                        scaleY = artScale
                      }
                  }
                ),
          ) {
            if (showLyrics && !state.isVideoMode) {
              LyricsPanel(
                state = lyricsState,
                positionSeconds = state.positionSeconds,
                isPlaying = state.isPlaying,
                tint = tint,
                onSeekTo = onSeekTo,
                onRetry = onRetryLyrics,
                modifier = Modifier.fillMaxSize().padding(4.dp).clip(RoundedCornerShape(24.dp)),
              )
            } else if (!state.isVideoMode) {
              AsyncImage(
                model = track.highResThumbnailUrl,
                contentDescription = track.title,
                contentScale = ContentScale.Crop,
                placeholder = painterResource(id = R.drawable.img_empty_vinyl),
                error = painterResource(id = R.drawable.img_empty_vinyl),
                modifier = Modifier.fillMaxSize().padding(4.dp).clip(RoundedCornerShape(24.dp)),
              )
            }
          }
        }

        if (state.playerError != null) {
          LiquidGlassSurface(
            shape = RoundedCornerShape(16.dp),
            glassAlpha = 0.56f,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
              Text(
                text = state.playerError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
              )
              LiquidGlassTextButton(label = "Siguiente", onClick = onSkipNext)
            }
          }
        }

        // Track Info + Glass Transport Deck
        LiquidGlassSurface(
          shape = RoundedCornerShape(28.dp),
          emphasis = GlassEmphasis.Prominent,
          glassAlpha = 0.52f,
          tint = tint,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp)) {
            Text(
              text = track.title,
              style = MaterialTheme.typography.headlineSmall,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
              text = track.artist,
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.height(10.dp))

            var isScrubbing by remember { mutableStateOf(false) }
            var scrubValue by remember { mutableFloatStateOf(0f) }
            val maxSec = state.durationSeconds.coerceAtLeast(1L).toFloat()
            val sliderPos =
              if (isScrubbing) scrubValue else state.positionSeconds.toFloat().coerceIn(0f, maxSec)

            Slider(
              value = sliderPos,
              onValueChange = {
                isScrubbing = true
                scrubValue = it
              },
              onValueChangeFinished = {
                onSeekTo(scrubValue.toLong())
                isScrubbing = false
              },
              valueRange = 0f..maxSec,
              colors = liquidGlassSliderColors(tint),
              modifier = Modifier.fillMaxWidth(),
            )

            Row(
              horizontalArrangement = Arrangement.SpaceBetween,
              modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            ) {
              Text(
                text = formatDurationSeconds(sliderPos.toLong()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Text(
                text = formatDurationSeconds(state.durationSeconds),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
              horizontalArrangement = Arrangement.SpaceEvenly,
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.fillMaxWidth(),
            ) {
              LiquidGlassIconButton(
                onClick = onToggleShuffle,
                icon = Icons.Rounded.Shuffle,
                contentDescription = "Aleatorio",
                highlighted = state.shuffleEnabled,
                tint =
                  if (state.shuffleEnabled) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.onSurfaceVariant,
              )
              LiquidGlassIconButton(
                onClick = onSkipPrevious,
                icon = Icons.Rounded.SkipPrevious,
                contentDescription = "Anterior",
                size = 54.dp,
                iconSize = 32.dp,
              )
              LiquidGlassCircleButton(
                onClick = onTogglePlayPause,
                contentDescription = if (state.isPlaying) "Pausar" else "Reproducir",
                size = 68.dp,
                filled = true,
                modifier = Modifier.testTag("full_player_play_pause"),
              ) {
                if (state.isBuffering) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 3.dp,
                  )
                } else {
                  Icon(
                    imageVector =
                      if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(36.dp),
                  )
                }
              }
              LiquidGlassIconButton(
                onClick = onSkipNext,
                icon = Icons.Rounded.SkipNext,
                contentDescription = "Siguiente",
                size = 54.dp,
                iconSize = 32.dp,
              )
              LiquidGlassIconButton(
                onClick = onCycleRepeat,
                icon =
                  if (state.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne
                  else Icons.Rounded.Repeat,
                contentDescription = "Repetir",
                highlighted = state.repeatMode != RepeatMode.OFF,
                tint =
                  if (state.repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }

    if (showQueueSheet) {
      QueueBottomSheet(
        queue = state.queue,
        currentIndex = state.currentIndex,
        onSelectIndex = { idx ->
          onSelectQueueIndex(idx)
          showQueueSheet = false
        },
        onRemoveIndex = onRemoveQueueIndex,
        onDismiss = { showQueueSheet = false },
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueBottomSheet(
  queue: List<MusicTrack>,
  currentIndex: Int,
  onSelectIndex: (Int) -> Unit,
  onRemoveIndex: (Int) -> Unit,
  onDismiss: () -> Unit,
) {
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    containerColor = liquidGlassMenuContainerColor(),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)
    ) {
      Text(
        text = "Cola temporal (${queue.size})",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = "Solo activa durante esta sesión (no se guarda en el dispositivo).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(14.dp))
      LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(queue, key = { idx, item -> "${idx}_${item.videoId}" }) { idx, item ->
          val active = idx == currentIndex
          LiquidGlassSurface(
            shape = RoundedCornerShape(14.dp),
            highlighted = active,
            glassAlpha = if (active) 0.65f else 0.45f,
            onClick = { onSelectIndex(idx) },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.padding(10.dp),
            ) {
              AsyncImage(
                model = item.highResThumbnailUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
              )
              Spacer(modifier = Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = item.title,
                  style = MaterialTheme.typography.titleSmall,
                  color =
                    if (active) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = item.artist,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (!active) {
                LiquidGlassIconButton(
                  onClick = { onRemoveIndex(idx) },
                  icon = Icons.Rounded.Close,
                  contentDescription = "Quitar de la cola",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  size = 44.dp,
                )
              }
            }
          }
        }
      }
    }
  }
}
