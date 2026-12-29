package com.example

import com.example.data.downloads.dedupeDownloadQueue
import com.example.data.downloads.downloadProgressFraction
import com.example.data.model.MusicTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadLogicTest {

  private fun track(id: String) =
    MusicTrack(
      videoId = id,
      title = "T$id",
      artist = "A",
      durationText = "3:00",
      durationSeconds = 180L,
      thumbnailUrl = "",
    )

  @Test
  fun progressFractionIsNullWhenLengthUnknown() {
    assertNull(downloadProgressFraction(50L, 0L))
    assertNull(downloadProgressFraction(50L, -1L))
  }

  @Test
  fun progressFractionClampsToUnitRange() {
    assertEquals(0.5f, downloadProgressFraction(50L, 100L)!!, 0.001f)
    assertEquals(1f, downloadProgressFraction(150L, 100L)!!, 0.001f)
    assertEquals(0f, downloadProgressFraction(0L, 100L)!!, 0.001f)
  }

  @Test
  fun dedupeKeepsFirstOccurrenceAndOrder() {
    val result = dedupeDownloadQueue(listOf(track("a"), track("b"), track("a"), track("c")))
    assertEquals(listOf("a", "b", "c"), result.map { it.videoId })
  }
}
