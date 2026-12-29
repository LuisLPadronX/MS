package com.example

import com.example.data.model.MusicTrack
import com.example.ui.canAdvanceQueue
import com.example.ui.dedupeQueueByVideoId
import com.example.ui.nextShuffleIndex
import com.example.ui.previousSequentialIndex
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueLogicTest {

  private fun track(videoId: String) =
    MusicTrack(
      videoId = videoId,
      title = "Title $videoId",
      artist = "Artist",
      durationText = "3:00",
      durationSeconds = 180L,
      thumbnailUrl = "",
    )

  @Test
  fun dedupeQueueByVideoId_keepsFirstOccurrenceAndOrder() {
    val queue = listOf(track("a"), track("b"), track("a"), track("c"), track("b"))
    assertEquals(listOf("a", "b", "c"), dedupeQueueByVideoId(queue).map { it.videoId })
    assertEquals(emptyList<MusicTrack>(), dedupeQueueByVideoId(emptyList()))
  }

  @Test
  fun nextShuffleIndex_neverReturnsCurrentOrPrevious() {
    val random = Random(42)
    repeat(200) {
      val next = nextShuffleIndex(queueSize = 5, currentIndex = 2, previousIndex = 4, random)
      assertTrue(next != null && next != 2 && next != 4 && next in 0 until 5)
    }
  }

  @Test
  fun nextShuffleIndex_twoTrackQueue_alternates() {
    val random = Random(7)
    repeat(50) {
      // With two tracks the previous one is the only candidate: it must be
      // allowed, otherwise shuffle would have nowhere to go.
      assertEquals(1, nextShuffleIndex(queueSize = 2, currentIndex = 0, previousIndex = 1, random))
      assertEquals(0, nextShuffleIndex(queueSize = 2, currentIndex = 1, previousIndex = 0, random))
    }
  }

  @Test
  fun nextShuffleIndex_singleOrEmptyQueue_returnsNull() {
    assertNull(nextShuffleIndex(queueSize = 1, currentIndex = 0, previousIndex = null))
    assertNull(nextShuffleIndex(queueSize = 0, currentIndex = -1, previousIndex = null))
  }

  @Test
  fun previousSequentialIndex_wrapsOnlyWithRepeatAll() {
    assertEquals(2, previousSequentialIndex(queueSize = 5, currentIndex = 3, repeatAll = false))
    assertEquals(0, previousSequentialIndex(queueSize = 5, currentIndex = 0, repeatAll = false))
    assertEquals(4, previousSequentialIndex(queueSize = 5, currentIndex = 0, repeatAll = true))
    assertEquals(0, previousSequentialIndex(queueSize = 0, currentIndex = -1, repeatAll = true))
  }

  @Test
  fun canAdvanceQueue_matchesSkipNextReach() {
    assertFalse(canAdvanceQueue(0, -1, shuffleEnabled = false, repeatAll = true))
    assertTrue(canAdvanceQueue(5, 2, shuffleEnabled = false, repeatAll = false))
    assertFalse(canAdvanceQueue(5, 4, shuffleEnabled = false, repeatAll = false))
    assertTrue(canAdvanceQueue(5, 4, shuffleEnabled = false, repeatAll = true))
    assertTrue(canAdvanceQueue(5, 4, shuffleEnabled = true, repeatAll = false))
    assertFalse(canAdvanceQueue(1, 0, shuffleEnabled = true, repeatAll = true))
  }
}
