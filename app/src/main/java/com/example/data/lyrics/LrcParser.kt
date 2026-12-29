package com.example.data.lyrics

/** One lyric line. [timeMs] is -1 for plain (unsynced) lyrics. */
data class LyricLine(val timeMs: Long, val text: String)

/** Parsed lyrics for a track, synced by line when [synced] is true. */
data class LyricsDoc(
  val lines: List<LyricLine>,
  val synced: Boolean,
  val instrumental: Boolean = false,
)

private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
private val OFFSET_TAG = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

/**
 * Parses LRC text into lines sorted by time. Handles multiple time tags on
 * one line (repeated choruses), centisecond/millisecond fractions, the
 * [offset:] tag and metadata tags ([ar:], [ti:], ...), which are skipped.
 * Blank timed lines are kept: they mark instrumental gaps.
 */
fun parseLrc(raw: String): List<LyricLine> {
  val offsetMs = OFFSET_TAG.find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
  val lines = mutableListOf<LyricLine>()
  for (rawLine in raw.lineSequence()) {
    val tags = TIME_TAG.findAll(rawLine).toList()
    if (tags.isEmpty()) continue
    val text = rawLine.replace(TIME_TAG, "").trim()
    for (tag in tags) {
      val minutes = tag.groupValues[1].toLong()
      val seconds = tag.groupValues[2].toLong()
      val fraction = tag.groupValues[3]
      val fractionMs =
        when (fraction.length) {
          0 -> 0L
          1 -> fraction.toLong() * 100L
          2 -> fraction.toLong() * 10L
          else -> fraction.take(3).toLong()
        }
      val timeMs = (minutes * 60L + seconds) * 1000L + fractionMs + offsetMs
      lines += LyricLine(timeMs = timeMs.coerceAtLeast(0L), text = text)
    }
  }
  return lines.sortedBy { it.timeMs }
}

/** Plain lyrics: one unsynced line per non-blank row. */
fun parsePlainLyrics(raw: String): List<LyricLine> =
  raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
    .map { LyricLine(timeMs = -1L, text = it) }.toList()

/**
 * Index of the line active at [positionMs]: the last line whose time has
 * passed, or -1 before the first line. [lines] must be sorted by time.
 */
fun currentLyricIndex(lines: List<LyricLine>, positionMs: Long): Int {
  var low = 0
  var high = lines.size - 1
  var result = -1
  while (low <= high) {
    val mid = (low + high) ushr 1
    if (lines[mid].timeMs <= positionMs) {
      result = mid
      low = mid + 1
    } else {
      high = mid - 1
    }
  }
  return result
}
