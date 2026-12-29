package com.example.ui

import com.example.data.model.MusicTrack
import kotlin.random.Random

/**
 * Pure queue helpers (Fase 4). Kept free of Android/ViewModel state so the
 * queue rules can be unit-tested without a player.
 */

/**
 * Drops later duplicates by videoId, keeping the first occurrence and the
 * original order. A queue with duplicates made every videoId lookup resolve
 * to the first index, so tapping the second copy played the first one.
 */
fun dedupeQueueByVideoId(tracks: List<MusicTrack>): List<MusicTrack> =
  tracks.distinctBy { it.videoId }

/**
 * Picks the next shuffle index: never the current track, and when the queue
 * has more than two tracks also never the previously played one, so shuffle
 * cannot ping-pong between two tracks. Returns null when there is nowhere
 * to go (queue of 0 or 1).
 */
fun nextShuffleIndex(
  queueSize: Int,
  currentIndex: Int,
  previousIndex: Int?,
  random: Random = Random.Default,
): Int? {
  if (queueSize <= 1) return null
  val candidates =
    (0 until queueSize).filter { index ->
      index != currentIndex && (queueSize <= 2 || index != previousIndex)
    }
  if (candidates.isEmpty()) return null
  return candidates[random.nextInt(candidates.size)]
}

/**
 * Sequential previous index, wrapping to the last track only with repeat-all.
 * At the start without repeat it stays at 0 (restart current track).
 */
fun previousSequentialIndex(queueSize: Int, currentIndex: Int, repeatAll: Boolean): Int =
  when {
    queueSize <= 0 -> 0
    currentIndex - 1 >= 0 -> currentIndex - 1
    repeatAll -> queueSize - 1
    else -> 0
  }

/**
 * Whether skip-next has anywhere to go: a sequential neighbour, a shuffle
 * pick in a multi-track queue, or wrap-around with repeat-all. Used by the
 * queue owner to decide restricted-track auto-advance and (later) crossfade
 * arming without consuming a shuffle pick.
 */
fun canAdvanceQueue(
  queueSize: Int,
  currentIndex: Int,
  shuffleEnabled: Boolean,
  repeatAll: Boolean,
): Boolean =
  when {
    queueSize <= 0 -> false
    shuffleEnabled && queueSize > 1 -> true
    currentIndex + 1 < queueSize -> true
    repeatAll && queueSize > 1 -> true
    else -> false
  }
