package com.example.data.history

import android.content.Context
import com.example.data.model.MusicTrack
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** One track in the local play history, with its confirmed play count. */
data class HistoryEntry(
  val track: MusicTrack,
  val playCount: Int = 1,
  val lastPlayedAtEpochMs: Long = 0L,
  val firstPlayedAtEpochMs: Long = 0L,
)

/**
 * Whole local history. [entries] is always most-recent-first with no
 * duplicate videoIds; [recordingEnabled] mirrors the settings toggle and is
 * persisted here too, so the service side honours a pause even when it
 * starts before any UI has synced settings in this process.
 */
data class HistoryState(
  val entries: List<HistoryEntry> = emptyList(),
  val recordingEnabled: Boolean = true,
) {
  /** Recently played tracks, most recent first. */
  fun recentTracks(limit: Int = MAX_HISTORY_ENTRIES): List<MusicTrack> =
    entries.take(limit.coerceAtLeast(0)).map { it.track }

  /** Most played entries: count first, recency breaks ties. */
  fun mostPlayed(limit: Int = MOST_PLAYED_LIMIT): List<HistoryEntry> =
    mostPlayedEntries(entries, limit)

  fun playCount(videoId: String): Int =
    entries.firstOrNull { it.track.videoId == videoId }?.playCount ?: 0
}

/** Hard cap: beyond this the least recently played entries fall off. */
const val MAX_HISTORY_ENTRIES = 200

const val MOST_PLAYED_LIMIT = 20

/**
 * Repairs a history read from disk (or built by hand): drops blank ids and
 * non-positive counts, merges duplicate videoIds (counts add up, latest
 * timestamp and newest track snapshot win), sorts most-recent-first and
 * applies the cap. Never throws on odd input.
 */
fun normalizeHistory(
  state: HistoryState,
  maxEntries: Int = MAX_HISTORY_ENTRIES,
): HistoryState {
  val byVideoId = LinkedHashMap<String, HistoryEntry>()
  for (entry in state.entries) {
    val videoId = entry.track.videoId
    if (videoId.isBlank() || entry.playCount <= 0) continue
    val existing = byVideoId[videoId]
    byVideoId[videoId] =
      if (existing == null) {
        entry
      } else {
        val newest =
          if (entry.lastPlayedAtEpochMs >= existing.lastPlayedAtEpochMs) entry else existing
        newest.copy(
          playCount = existing.playCount + entry.playCount,
          lastPlayedAtEpochMs =
            maxOf(existing.lastPlayedAtEpochMs, entry.lastPlayedAtEpochMs),
          firstPlayedAtEpochMs =
            listOf(existing.firstPlayedAtEpochMs, entry.firstPlayedAtEpochMs)
              .filter { it > 0L }
              .minOrNull() ?: 0L,
        )
      }
  }
  // Stable sort: equal timestamps keep their previous relative order, so a
  // just-recorded play stays in front even within the same millisecond.
  val sorted = byVideoId.values.sortedByDescending { it.lastPlayedAtEpochMs }
  return state.copy(entries = sorted.take(maxEntries.coerceAtLeast(0)))
}

/**
 * Records one confirmed play: the track jumps to the front of Recientes and
 * its count grows by one. The newest track snapshot replaces the stored one
 * so titles/thumbnails stay fresh. Pure; the repository decides whether
 * recording is paused before calling this.
 */
fun recordPlay(
  state: HistoryState,
  track: MusicTrack,
  nowEpochMs: Long,
  maxEntries: Int = MAX_HISTORY_ENTRIES,
): HistoryState {
  if (track.videoId.isBlank()) return state
  val existing = state.entries.firstOrNull { it.track.videoId == track.videoId }
  val updated =
    HistoryEntry(
      track = track,
      playCount = (existing?.playCount ?: 0) + 1,
      lastPlayedAtEpochMs = nowEpochMs,
      firstPlayedAtEpochMs =
        existing?.firstPlayedAtEpochMs?.takeIf { it > 0L } ?: nowEpochMs,
    )
  val rest = state.entries.filterNot { it.track.videoId == track.videoId }
  return normalizeHistory(state.copy(entries = listOf(updated) + rest), maxEntries)
}

/** Most played first; ties go to the most recently played. */
fun mostPlayedEntries(
  entries: List<HistoryEntry>,
  limit: Int = MOST_PLAYED_LIMIT,
): List<HistoryEntry> =
  entries
    .sortedWith(
      compareByDescending<HistoryEntry> { it.playCount }
        .thenByDescending { it.lastPlayedAtEpochMs }
    )
    .take(limit.coerceAtLeast(0))

/** Empties the history but keeps the recording toggle as it was. */
fun clearHistory(state: HistoryState): HistoryState = state.copy(entries = emptyList())

/**
 * Local play history persisted as one JSON file in private app storage
 * (`filesDir/sonora_history/history.json`), next to — but separate from —
 * the library file, so neither format can break the other. No account, no
 * sync, no telemetry, no export: nothing here ever leaves the device.
 *
 * Writes follow the library pattern: temp file, previous file copied to
 * `history.json.bak`, rename over the main file. On load, a corrupt main
 * file falls back to the backup, and a corrupt backup to an empty history
 * instead of crashing.
 *
 * One instance per process (see PlaybackBridge): the service side records
 * confirmed plays through it and the UI observes the same [state], so
 * history keeps recording with no UI alive.
 */
class HistoryRepository(context: Context) {

  private val appContext = context.applicationContext
  private val historyRoot =
    File(appContext.filesDir, HISTORY_DIR_NAME).apply { mkdirs() }
  private val historyFile = File(historyRoot, HISTORY_FILE_NAME)
  private val backupFile = File(historyRoot, "$HISTORY_FILE_NAME.bak")
  private val tempFile = File(historyRoot, "$HISTORY_FILE_NAME.tmp")

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val persistMutex = Mutex()
  private val mutationLock = Any()

  private val _state = MutableStateFlow(loadFromDisk())
  val state: StateFlow<HistoryState> = _state.asStateFlow()

  /**
   * Records a play that actually sounded (engine confirmation, once per
   * load). No-op while recording is paused. Safe from any thread.
   */
  fun recordConfirmedPlay(track: MusicTrack) {
    synchronized(mutationLock) {
      if (!_state.value.recordingEnabled) return
      _state.value = recordPlay(_state.value, track, System.currentTimeMillis())
    }
    persistAsync()
  }

  /** Pauses/resumes recording; persisted so a headless start honours it. */
  fun setRecordingEnabled(enabled: Boolean) {
    synchronized(mutationLock) {
      if (_state.value.recordingEnabled == enabled) return
      _state.value = _state.value.copy(recordingEnabled = enabled)
    }
    persistAsync()
  }

  fun clear() {
    synchronized(mutationLock) {
      if (_state.value.entries.isEmpty()) return
      _state.value = clearHistory(_state.value)
    }
    persistAsync()
  }

  private fun persistAsync() {
    scope.launch {
      persistMutex.withLock {
        // Persist the newest snapshot, not the one captured at launch time,
        // so a burst of plays cannot write an older state last.
        runCatching { writeAtomically(_state.value) }
      }
    }
  }

  private fun loadFromDisk(): HistoryState {
    tempFile.delete()
    return readHistoryFile(historyFile) ?: readHistoryFile(backupFile) ?: HistoryState()
  }

  private fun readHistoryFile(file: File): HistoryState? {
    if (!file.exists() || file.length() == 0L) return null
    return runCatching {
      val root = JSONObject(file.readText())
      val entriesArray = root.optJSONArray("entries")
      val entries = mutableListOf<HistoryEntry>()
      if (entriesArray != null) {
        for (i in 0 until entriesArray.length()) {
          val obj = entriesArray.optJSONObject(i) ?: continue
          val track = parseTrack(obj.optJSONObject("track")) ?: continue
          entries +=
            HistoryEntry(
              track = track,
              playCount = obj.optInt("playCount", 0),
              lastPlayedAtEpochMs = obj.optLong("lastPlayedAtMs", 0L),
              firstPlayedAtEpochMs = obj.optLong("firstPlayedAtMs", 0L),
            )
        }
      }
      normalizeHistory(
        HistoryState(
          entries = entries,
          recordingEnabled = root.optBoolean("recordingEnabled", true),
        )
      )
    }.getOrNull()
  }

  private fun parseTrack(obj: JSONObject?): MusicTrack? {
    if (obj == null) return null
    val videoId = obj.optString("videoId", "")
    if (videoId.isBlank()) return null
    return MusicTrack(
      videoId = videoId,
      title = obj.optString("title", "Pista"),
      artist = obj.optString("artist", "YouTube"),
      durationText = obj.optString("durationText", ""),
      durationSeconds = obj.optLong("durationSeconds", 0L),
      thumbnailUrl = obj.optString("thumbnailUrl", ""),
    )
  }

  private fun writeAtomically(state: HistoryState) {
    val root =
      JSONObject().apply {
        put("version", HISTORY_FORMAT_VERSION)
        put("recordingEnabled", state.recordingEnabled)
        put(
          "entries",
          JSONArray().apply {
            state.entries.forEach { entry ->
              put(
                JSONObject().apply {
                  put("track", trackToJson(entry.track))
                  put("playCount", entry.playCount)
                  put("lastPlayedAtMs", entry.lastPlayedAtEpochMs)
                  put("firstPlayedAtMs", entry.firstPlayedAtEpochMs)
                }
              )
            }
          },
        )
      }
    tempFile.writeText(root.toString())
    if (historyFile.exists()) {
      runCatching { historyFile.copyTo(backupFile, overwrite = true) }
    }
    if (!tempFile.renameTo(historyFile)) {
      // Rename can fail across some filesystems; fall back to a direct copy
      // so the mutation is not silently lost.
      tempFile.copyTo(historyFile, overwrite = true)
      tempFile.delete()
    }
  }

  private fun trackToJson(track: MusicTrack): JSONObject =
    JSONObject().apply {
      put("videoId", track.videoId)
      put("title", track.title)
      put("artist", track.artist)
      put("durationText", track.durationText)
      put("durationSeconds", track.durationSeconds)
      put("thumbnailUrl", track.thumbnailUrl)
    }

  companion object {
    const val HISTORY_DIR_NAME = "sonora_history"
    private const val HISTORY_FILE_NAME = "history.json"
    private const val HISTORY_FORMAT_VERSION = 1
  }
}
