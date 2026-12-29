package com.example

import com.example.data.history.HistoryEntry
import com.example.data.history.HistoryState
import com.example.data.history.clearHistory
import com.example.data.history.mostPlayedEntries
import com.example.data.history.normalizeHistory
import com.example.data.history.recordPlay
import com.example.data.model.MusicTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryLogicTest {

  private fun track(id: String, title: String = "T$id") =
    MusicTrack(
      videoId = id,
      title = title,
      artist = "A",
      durationText = "3:00",
      durationSeconds = 180L,
      thumbnailUrl = "",
    )

  @Test
  fun recordPlayPutsNewestFirstWithoutDuplicatesAndCounts() {
    var state = HistoryState()
    state = recordPlay(state, track("a"), nowEpochMs = 100L)
    state = recordPlay(state, track("b"), nowEpochMs = 200L)
    assertEquals(listOf("b", "a"), state.entries.map { it.track.videoId })
    assertEquals(1, state.playCount("a"))

    // Replaying "a" moves it back to the front and grows its count.
    state = recordPlay(state, track("a", title = "A renovada"), nowEpochMs = 300L)
    assertEquals(listOf("a", "b"), state.entries.map { it.track.videoId })
    assertEquals(2, state.playCount("a"))
    assertEquals(1, state.playCount("b"))
    assertEquals("A renovada", state.entries.first().track.title)
    assertEquals(100L, state.entries.first().firstPlayedAtEpochMs)
    assertEquals(300L, state.entries.first().lastPlayedAtEpochMs)
  }

  @Test
  fun recordPlayIgnoresBlankVideoId() {
    val state = recordPlay(HistoryState(), track(""), nowEpochMs = 100L)
    assertTrue(state.entries.isEmpty())
  }

  @Test
  fun recordPlayAppliesCapDroppingLeastRecent() {
    var state = HistoryState()
    for (i in 1..5) {
      state = recordPlay(state, track("t$i"), nowEpochMs = i * 100L, maxEntries = 3)
    }
    assertEquals(listOf("t5", "t4", "t3"), state.entries.map { it.track.videoId })

    // A capped-out track that plays again re-enters as a fresh entry.
    state = recordPlay(state, track("t1"), nowEpochMs = 600L, maxEntries = 3)
    assertEquals(listOf("t1", "t5", "t4"), state.entries.map { it.track.videoId })
    assertEquals(1, state.playCount("t1"))
  }

  @Test
  fun mostPlayedOrdersByCountThenRecencyAndLimits() {
    var state = HistoryState()
    state = recordPlay(state, track("a"), nowEpochMs = 100L)
    state = recordPlay(state, track("b"), nowEpochMs = 200L)
    state = recordPlay(state, track("a"), nowEpochMs = 300L)
    state = recordPlay(state, track("c"), nowEpochMs = 400L)
    state = recordPlay(state, track("b"), nowEpochMs = 500L)

    // a and b tie at 2 plays; b played more recently, so it leads.
    assertEquals(
      listOf("b", "a", "c"),
      mostPlayedEntries(state.entries).map { it.track.videoId },
    )
    assertEquals(
      listOf("b", "a"),
      state.mostPlayed(limit = 2).map { it.track.videoId },
    )
    assertEquals(listOf("b", "a", "c"), state.recentTracks().map { it.videoId })
  }

  @Test
  fun normalizeMergesDuplicatesAndDropsJunk() {
    val corrupt =
      HistoryState(
        entries =
          listOf(
            HistoryEntry(track("a", title = "vieja"), playCount = 2, lastPlayedAtEpochMs = 100L, firstPlayedAtEpochMs = 50L),
            HistoryEntry(track(""), playCount = 5, lastPlayedAtEpochMs = 900L),
            HistoryEntry(track("b"), playCount = 0, lastPlayedAtEpochMs = 800L),
            HistoryEntry(track("a", title = "nueva"), playCount = 3, lastPlayedAtEpochMs = 400L, firstPlayedAtEpochMs = 60L),
            HistoryEntry(track("c"), playCount = 1, lastPlayedAtEpochMs = 200L),
          ),
        recordingEnabled = false,
      )
    val clean = normalizeHistory(corrupt)
    assertEquals(listOf("a", "c"), clean.entries.map { it.track.videoId })
    assertEquals(5, clean.playCount("a"))
    assertEquals("nueva", clean.entries.first().track.title)
    assertEquals(400L, clean.entries.first().lastPlayedAtEpochMs)
    assertEquals(50L, clean.entries.first().firstPlayedAtEpochMs)
    assertFalse(clean.recordingEnabled)
  }

  @Test
  fun normalizeSortsByRecencyAndCaps() {
    val state =
      HistoryState(
        entries =
          listOf(
            HistoryEntry(track("a"), playCount = 1, lastPlayedAtEpochMs = 100L),
            HistoryEntry(track("b"), playCount = 1, lastPlayedAtEpochMs = 300L),
            HistoryEntry(track("c"), playCount = 1, lastPlayedAtEpochMs = 200L),
          )
      )
    val clean = normalizeHistory(state, maxEntries = 2)
    assertEquals(listOf("b", "c"), clean.entries.map { it.track.videoId })
  }

  @Test
  fun clearHistoryKeepsRecordingToggle() {
    var state = recordPlay(HistoryState(recordingEnabled = false), track("a"), 100L)
    state = clearHistory(state)
    assertTrue(state.entries.isEmpty())
    assertFalse(state.recordingEnabled)
  }
}
