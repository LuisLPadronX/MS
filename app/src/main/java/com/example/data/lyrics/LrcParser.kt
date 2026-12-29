package com.example.data.lyrics

/** One word with its own start time, from enhanced LRC `<mm:ss.xx>` tags. */
data class LyricWord(val timeMs: Long, val text: String)

/**
 * One lyric line. [timeMs] is -1 for plain (unsynced) lyrics. [words] is
 * only filled when the source carries real per-word timing (enhanced LRC);
 * most LRCLIB entries do not, and the panel then interpolates instead.
 */
data class LyricLine(
  val timeMs: Long,
  val text: String,
  val words: List<LyricWord> = emptyList(),
)

/** Parsed lyrics for a track, synced by line when [synced] is true. */
data class LyricsDoc(
  val lines: List<LyricLine>,
  val synced: Boolean,
  val instrumental: Boolean = false,
)

private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
private val WORD_TAG = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
private val OFFSET_TAG = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
private val WHITESPACE = Regex("""\s+""")

private fun tagTimeMs(minutes: String, seconds: String, fraction: String): Long {
  val fractionMs =
    when (fraction.length) {
      0 -> 0L
      1 -> fraction.toLong() * 100L
      2 -> fraction.toLong() * 10L
      else -> fraction.take(3).toLong()
    }
  return (minutes.toLong() * 60L + seconds.toLong()) * 1000L + fractionMs
}

/**
 * Parses LRC text into lines sorted by time. Handles multiple time tags on
 * one line (repeated choruses), centisecond/millisecond fractions, the
 * [offset:] tag, metadata tags ([ar:], [ti:], ...), which are skipped, and
 * enhanced-LRC word tags (`<mm:ss.xx>word`), kept in [LyricLine.words] with
 * the plain text rebuilt from them. Blank timed lines are kept: they mark
 * instrumental gaps.
 */
fun parseLrc(raw: String): List<LyricLine> {
  val offsetMs = OFFSET_TAG.find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
  val lines = mutableListOf<LyricLine>()
  for (rawLine in raw.lineSequence()) {
    val tags = TIME_TAG.findAll(rawLine).toList()
    if (tags.isEmpty()) continue
    val body = rawLine.replace(TIME_TAG, "")
    val wordTags = WORD_TAG.findAll(body).toList()
    val baseWords: List<LyricWord>
    val text: String
    if (wordTags.isEmpty()) {
      baseWords = emptyList()
      text = body.trim()
    } else {
      val parsed = mutableListOf<LyricWord>()
      for ((index, wordTag) in wordTags.withIndex()) {
        val start = wordTag.range.last + 1
        val end = wordTags.getOrNull(index + 1)?.range?.first ?: body.length
        val wordText = body.substring(start, end).trim()
        if (wordText.isEmpty()) continue
        val wordTime =
          tagTimeMs(wordTag.groupValues[1], wordTag.groupValues[2], wordTag.groupValues[3]) +
            offsetMs
        parsed += LyricWord(timeMs = wordTime.coerceAtLeast(0L), text = wordText)
      }
      baseWords = parsed
      text =
        if (parsed.isNotEmpty()) parsed.joinToString(" ") { it.text }
        else body.replace(WORD_TAG, "").replace(WHITESPACE, " ").trim()
    }
    val firstTagMs =
      tagTimeMs(tags.first().groupValues[1], tags.first().groupValues[2], tags.first().groupValues[3])
    for (tag in tags) {
      val tagMs = tagTimeMs(tag.groupValues[1], tag.groupValues[2], tag.groupValues[3])
      val timeMs = tagMs + offsetMs
      val shiftMs = tagMs - firstTagMs
      val words =
        if (shiftMs == 0L) baseWords
        else baseWords.map { it.copy(timeMs = (it.timeMs + shiftMs).coerceAtLeast(0L)) }
      lines += LyricLine(timeMs = timeMs.coerceAtLeast(0L), text = text, words = words)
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

/**
 * How many characters of [line] count as already sung at [positionMs], for
 * the word-by-word highlight. [lineEndMs] is the next line's start (or the
 * track end); pass [Long.MAX_VALUE] when unknown.
 *
 * With real word timing this follows the word tags, easing across each word
 * until the next one starts. Without it, this is an interpolation, not real
 * timing: the line's span is shared out across its words in proportion to
 * their length. The span is capped so a long instrumental gap after the
 * line does not make the highlight crawl.
 */
fun sungCharCount(line: LyricLine, lineEndMs: Long, positionMs: Long): Int {
  val text = line.text
  if (text.isEmpty() || positionMs <= line.timeMs) return 0
  val capMs = line.timeMs + MAX_LINE_SPAN_MS
  val endMs = minOf(lineEndMs, capMs).coerceAtLeast(line.timeMs + 1L)
  if (positionMs >= endMs) return text.length

  if (line.words.isNotEmpty()) {
    var sung = 0
    var charOffset = 0
    for ((index, word) in line.words.withIndex()) {
      val wordEndMs = line.words.getOrNull(index + 1)?.timeMs ?: endMs
      when {
        positionMs >= wordEndMs -> sung = charOffset + word.text.length
        positionMs > word.timeMs -> {
          val span = (wordEndMs - word.timeMs).coerceAtLeast(1L)
          val fraction = (positionMs - word.timeMs).toFloat() / span.toFloat()
          sung = charOffset + (word.text.length * fraction).toInt()
          return sung.coerceIn(0, text.length)
        }
        else -> return sung.coerceIn(0, text.length)
      }
      charOffset += word.text.length + 1
    }
    return sung.coerceIn(0, text.length)
  }

  val words = text.split(' ').filter { it.isNotEmpty() }
  if (words.isEmpty()) return 0
  val totalWeight = words.sumOf { it.length + 1 }.toFloat()
  val elapsedFraction = (positionMs - line.timeMs).toFloat() / (endMs - line.timeMs).toFloat()
  var weightBefore = 0f
  var charOffset = 0
  for (word in words) {
    val wordWeight = (word.length + 1).toFloat()
    val wordStartFraction = weightBefore / totalWeight
    val wordEndFraction = (weightBefore + wordWeight) / totalWeight
    when {
      elapsedFraction >= wordEndFraction -> {
        weightBefore += wordWeight
        charOffset += word.length + 1
      }
      elapsedFraction > wordStartFraction -> {
        val within = (elapsedFraction - wordStartFraction) / (wordEndFraction - wordStartFraction)
        return (charOffset + (word.length * within).toInt()).coerceIn(0, text.length)
      }
      else -> return charOffset.coerceIn(0, text.length)
    }
  }
  return text.length
}

/** Longest span the highlight will stretch over, however far the next line is. */
private const val MAX_LINE_SPAN_MS = 12_000L
