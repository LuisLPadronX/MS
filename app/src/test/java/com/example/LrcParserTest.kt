package com.example

import com.example.data.lyrics.cleanArtistName
import com.example.data.lyrics.cleanTrackTitle
import com.example.data.lyrics.currentLyricIndex
import com.example.data.lyrics.parseLrc
import com.example.data.lyrics.parsePlainLyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {

  @Test
  fun parseLrc_readsCentisecondsAndSortsByTime() {
    val lines =
      parseLrc(
        """
        [ar:Someone]
        [00:12.50] second
        [00:05.00] first
        [01:02.345] third
        """.trimIndent()
      )
    assertEquals(listOf("first", "second", "third"), lines.map { it.text })
    assertEquals(listOf(5_000L, 12_500L, 62_345L), lines.map { it.timeMs })
  }

  @Test
  fun parseLrc_expandsMultipleTagsAndKeepsBlankGapLines() {
    val lines = parseLrc("[00:10.00][00:40.00] chorus\n[00:20.00]")
    assertEquals(3, lines.size)
    assertEquals("chorus", lines[0].text)
    assertEquals("", lines[1].text)
    assertEquals(40_000L, lines[2].timeMs)
    assertEquals("chorus", lines[2].text)
  }

  @Test
  fun parseLrc_appliesOffsetTag() {
    val lines = parseLrc("[offset:+500]\n[00:10.00] line")
    assertEquals(10_500L, lines.single().timeMs)
  }

  @Test
  fun parsePlainLyrics_skipsBlankRowsAndStaysUnsynced() {
    val lines = parsePlainLyrics("one\n\n  two  \n")
    assertEquals(listOf("one", "two"), lines.map { it.text })
    assertTrue(lines.all { it.timeMs == -1L })
  }

  @Test
  fun currentLyricIndex_findsLastLineThatAlreadyStarted() {
    val lines = parseLrc("[00:05.00] a\n[00:10.00] b\n[00:15.00] c")
    assertEquals(-1, currentLyricIndex(lines, 4_999L))
    assertEquals(0, currentLyricIndex(lines, 5_000L))
    assertEquals(1, currentLyricIndex(lines, 14_999L))
    assertEquals(2, currentLyricIndex(lines, 999_000L))
  }

  @Test
  fun cleanTrackTitle_stripsUploadNoiseAndArtistPrefix() {
    assertEquals(
      "Bohemian Rhapsody",
      cleanTrackTitle("Queen - Bohemian Rhapsody (Official Video) [4K]", "Queen"),
    )
    assertEquals("Song", cleanTrackTitle("Song (Official Audio)", "Someone - Topic"))
    // Meaningful bracket text survives.
    assertEquals("Song (Acoustic)", cleanTrackTitle("Song (Acoustic)", "Someone"))
  }

  @Test
  fun cleanArtistName_stripsChannelSuffixes() {
    assertEquals("Someone", cleanArtistName("Someone - Topic"))
    assertEquals("Someone", cleanArtistName("SomeoneVEVO"))
    assertEquals("Someone", cleanArtistName(" Someone "))
  }
}
