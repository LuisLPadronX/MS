package com.example

import com.example.data.lyrics.cleanArtistName
import com.example.data.lyrics.cleanTrackTitle
import com.example.data.lyrics.currentLyricIndex
import com.example.data.lyrics.parseLrc
import com.example.data.lyrics.parsePlainLyrics
import com.example.data.lyrics.sungCharCount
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

  @Test
  fun parseLrc_readsEnhancedWordTags() {
    val line = parseLrc("[00:10.00]<00:10.00>Hello <00:10.50>brave <00:11.00>world").single()
    assertEquals("Hello brave world", line.text)
    assertEquals(listOf(10_000L, 10_500L, 11_000L), line.words.map { it.timeMs })
    assertEquals(listOf("Hello", "brave", "world"), line.words.map { it.text })
  }

  @Test
  fun sungCharCount_followsRealWordTiming() {
    val line = parseLrc("[00:10.00]<00:10.00>Hello <00:10.50>brave <00:11.00>world").single()
    assertEquals(0, sungCharCount(line, 12_000L, 10_000L))
    assertEquals(5, sungCharCount(line, 12_000L, 10_500L))
    assertTrue(sungCharCount(line, 12_000L, 10_750L) in 6..11)
    assertEquals(line.text.length, sungCharCount(line, 12_000L, 12_000L))
  }

  @Test
  fun sungCharCount_interpolatesWithoutWordTiming() {
    val line = parseLrc("[00:10.00] one two three").single()
    assertEquals(0, sungCharCount(line, 14_000L, 10_000L))
    val mid = sungCharCount(line, 14_000L, 12_000L)
    assertTrue(mid in 1 until line.text.length)
    assertEquals(line.text.length, sungCharCount(line, 14_000L, 14_000L))
    // A long gap to the next line is capped, not crawled across.
    assertEquals(line.text.length, sungCharCount(line, 600_000L, 23_000L))
  }
}
