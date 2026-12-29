package com.example.data.lyrics

import android.content.Context
import com.example.data.model.MusicTrack
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Synced lyrics from LRCLIB (https://lrclib.net), a free public lyrics
 * database that needs no API key or account.
 *
 * Privacy: the only data that leaves the device is the cleaned track
 * title, artist name and duration, sent to lrclib.net to find the match.
 * No identifiers, no listening history, no telemetry. Results (including
 * "not found", for a week) are cached in the app cache directory keyed by
 * videoId, so repeat plays and offline cache playback need no network.
 *
 * Matching: exact signature first (/api/get), then search (/api/search)
 * picking the candidate whose duration is closest, because YouTube titles
 * are noisy and the same song exists in many editions. Synced (LRC) lyrics
 * are preferred; plain lyrics are the fallback.
 */
class LyricsRepository(
  context: Context,
  private val client: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(8, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .build(),
) {
  private val cacheRoot =
    File(context.applicationContext.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }

  /** Success with null means: no lyrics found for this track. */
  suspend fun fetchLyrics(track: MusicTrack): Result<LyricsDoc?> =
    withContext(Dispatchers.IO) {
      try {
        readCache(track.videoId)?.let { return@withContext Result.success(it) }
        val doc = fetchFromNetwork(track)
        writeCache(track.videoId, doc)
        Result.success(doc)
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: LyricsNotFoundCached) {
        Result.success(null)
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  private fun fetchFromNetwork(track: MusicTrack): LyricsDoc? {
    val title = cleanTrackTitle(track.title, track.artist)
    val artist = cleanArtistName(track.artist)
    if (title.isBlank() || artist.isBlank()) return null

    val exact =
      getJson(
        "https://lrclib.net/api/get".toHttpUrl().newBuilder()
          .addQueryParameter("track_name", title)
          .addQueryParameter("artist_name", artist)
          .apply {
            if (track.durationSeconds > 0L) {
              addQueryParameter("duration", track.durationSeconds.toString())
            }
          }
          .build().toString()
      ) as? JSONObject
    exact?.let { recordToDoc(it)?.let { doc -> return doc } }

    val results =
      getJson(
        "https://lrclib.net/api/search".toHttpUrl().newBuilder()
          .addQueryParameter("track_name", title)
          .addQueryParameter("artist_name", artist)
          .build().toString()
      ) as? JSONArray ?: return null

    val candidates = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
    fun durationDiff(record: JSONObject): Long {
      val duration = record.optLong("duration", -1L)
      return if (duration <= 0L || track.durationSeconds <= 0L) Long.MAX_VALUE
      else abs(duration - track.durationSeconds)
    }
    // Synced first, then plain; in both cases only close-duration matches,
    // so a live/remix edition does not lend its timings to the studio cut.
    val synced =
      candidates
        .filter { !it.isNull("syncedLyrics") && durationDiff(it) <= MAX_DURATION_DIFF_SECONDS }
        .minByOrNull { durationDiff(it) }
    synced?.let { recordToDoc(it)?.let { doc -> return doc } }
    val plain =
      candidates
        .filter { !it.isNull("plainLyrics") && durationDiff(it) <= MAX_DURATION_DIFF_SECONDS }
        .minByOrNull { durationDiff(it) }
    plain?.let { recordToDoc(it)?.let { doc -> return doc } }
    if (candidates.isNotEmpty() && candidates.all { it.optBoolean("instrumental", false) }) {
      return LyricsDoc(lines = emptyList(), synced = false, instrumental = true)
    }
    return null
  }

  private fun recordToDoc(record: JSONObject): LyricsDoc? {
    if (record.optBoolean("instrumental", false)) {
      return LyricsDoc(lines = emptyList(), synced = false, instrumental = true)
    }
    if (!record.isNull("syncedLyrics")) {
      val lines = parseLrc(record.optString("syncedLyrics"))
      if (lines.isNotEmpty()) return LyricsDoc(lines = lines, synced = true)
    }
    if (!record.isNull("plainLyrics")) {
      val lines = parsePlainLyrics(record.optString("plainLyrics"))
      if (lines.isNotEmpty()) return LyricsDoc(lines = lines, synced = false)
    }
    return null
  }

  /** Returns JSONObject/JSONArray, or null on 404/other non-200. */
  private fun getJson(url: String): Any? {
    val request =
      Request.Builder().url(url).header("User-Agent", USER_AGENT).get().build()
    client.newCall(request).execute().use { response ->
      if (!response.isSuccessful) return null
      val body = response.body?.string()?.trim().orEmpty()
      return when {
        body.startsWith("{") -> JSONObject(body)
        body.startsWith("[") -> JSONArray(body)
        else -> null
      }
    }
  }

  // --- Local cache -------------------------------------------------------

  private fun cacheFile(videoId: String): File =
    File(cacheRoot, videoId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

  /** Cached doc, or null when there is no usable cache entry. */
  private fun readCache(videoId: String): LyricsDoc? {
    val file = cacheFile(videoId)
    if (!file.isFile) return null
    val json = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return null
    if (!json.optBoolean("found", false)) {
      val ageMs = System.currentTimeMillis() - json.optLong("savedAtMs", 0L)
      // Negative entries expire so newly contributed lyrics can appear;
      // signal "not found" by throwing into the caller's null path.
      if (ageMs < NEGATIVE_CACHE_TTL_MS) throw LyricsNotFoundCached()
      return null
    }
    if (json.optBoolean("instrumental", false)) {
      return LyricsDoc(lines = emptyList(), synced = false, instrumental = true)
    }
    val raw = json.optString("raw")
    val synced = json.optBoolean("synced", false)
    val lines = if (synced) parseLrc(raw) else parsePlainLyrics(raw)
    return if (lines.isEmpty()) null else LyricsDoc(lines = lines, synced = synced)
  }

  private fun writeCache(videoId: String, doc: LyricsDoc?) {
    runCatching {
      val json = JSONObject()
      json.put("found", doc != null)
      json.put("savedAtMs", System.currentTimeMillis())
      if (doc != null) {
        json.put("instrumental", doc.instrumental)
        json.put("synced", doc.synced)
        json.put(
          "raw",
          if (doc.synced) {
            doc.lines.joinToString("\n") { line ->
              val totalSeconds = line.timeMs / 1000L
              "[%02d:%02d.%02d] %s".format(
                totalSeconds / 60L,
                totalSeconds % 60L,
                (line.timeMs % 1000L) / 10L,
                line.text,
              )
            }
          } else {
            doc.lines.joinToString("\n") { it.text }
          },
        )
      }
      cacheFile(videoId).writeText(json.toString())
    }
  }

  private class LyricsNotFoundCached : Exception()

  private companion object {
    const val CACHE_DIR_NAME = "lyrics"
    const val MAX_DURATION_DIFF_SECONDS = 5L
    const val NEGATIVE_CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
    // LRCLIB asks clients to identify themselves in the User-Agent.
    const val USER_AGENT = "Sonora/1.0 (personal Android music client)"
  }
}

private val BRACKET_SEGMENT = Regex("""[\(\[][^)\]]*[\)\]]""")
private val NOISE_WORDS =
  listOf(
    "official", "video", "audio", "lyrics", "lyric", "letra", "visualizer",
    "remaster", "hd", "4k", "mv", "m/v", "explicit", "clean version",
  )

/**
 * YouTube titles carry upload noise ("Song (Official Video) [4K]") and
 * often repeat the artist ("Artist - Song"). Strip both so the LRCLIB
 * signature matches the actual track name.
 */
internal fun cleanTrackTitle(rawTitle: String, rawArtist: String): String {
  var title = rawTitle.trim()
  val artist = cleanArtistName(rawArtist)
  if (artist.isNotBlank()) {
    val prefix = "$artist - "
    if (title.startsWith(prefix, ignoreCase = true)) {
      title = title.substring(prefix.length).trim()
    }
  }
  title =
    BRACKET_SEGMENT.replace(title) { match ->
      val segment = match.value.lowercase()
      if (NOISE_WORDS.any { segment.contains(it) }) "" else match.value
    }
  return title.replace(Regex("""\s+"""), " ").trim(' ', '-', '–', '|')
}

/** "Artist - Topic" and "ArtistVEVO" are channel names, not artist names. */
internal fun cleanArtistName(rawArtist: String): String =
  rawArtist.trim()
    .removeSuffix(" - Topic")
    .removeSuffix("VEVO")
    .trim()
