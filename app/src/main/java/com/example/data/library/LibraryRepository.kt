package com.example.data.library

import android.content.Context
import com.example.data.model.MusicTrack
import java.io.File
import java.util.UUID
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

/** A user-made local playlist. Order of [tracks] is the play order. */
data class LocalPlaylist(
  val id: String,
  val name: String,
  val tracks: List<MusicTrack> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

/** Whole local library: favorites plus playlists, all on-device only. */
data class LibraryState(
  val favorites: List<MusicTrack> = emptyList(),
  val playlists: List<LocalPlaylist> = emptyList(),
) {
  fun isFavorite(videoId: String): Boolean = favorites.any { it.videoId == videoId }

  fun playlistById(id: String): LocalPlaylist? = playlists.firstOrNull { it.id == id }
}

const val MAX_PLAYLIST_NAME_LENGTH = 60

/** Trims and caps a playlist name; blank names are rejected by callers. */
fun sanitizePlaylistName(raw: String): String =
  raw.trim().replace(Regex("\\s+"), " ").take(MAX_PLAYLIST_NAME_LENGTH).trim()

/** First occurrence wins, order preserved, blank ids dropped. */
fun dedupeTracks(tracks: List<MusicTrack>): List<MusicTrack> =
  tracks.filter { it.videoId.isNotBlank() }.distinctBy { it.videoId }

/**
 * Repairs a library read from disk (or built by hand): dedupes favorites and
 * playlist tracks by videoId, drops playlists with blank/duplicate ids or
 * blank names, and sanitizes names. Never throws on odd input.
 */
fun normalizeLibrary(state: LibraryState): LibraryState {
  val seenIds = mutableSetOf<String>()
  val playlists =
    state.playlists.mapNotNull { playlist ->
      val name = sanitizePlaylistName(playlist.name)
      if (playlist.id.isBlank() || name.isBlank() || !seenIds.add(playlist.id)) {
        null
      } else {
        playlist.copy(name = name, tracks = dedupeTracks(playlist.tracks))
      }
    }
  return LibraryState(favorites = dedupeTracks(state.favorites), playlists = playlists)
}

/** Adds the track as favorite, or removes it if it already was one. */
fun toggleFavorite(state: LibraryState, track: MusicTrack): LibraryState =
  if (state.isFavorite(track.videoId)) {
    state.copy(favorites = state.favorites.filterNot { it.videoId == track.videoId })
  } else {
    state.copy(favorites = dedupeTracks(listOf(track) + state.favorites))
  }

fun createPlaylist(
  state: LibraryState,
  id: String,
  name: String,
  initialTrack: MusicTrack? = null,
  nowEpochMs: Long = 0L,
): LibraryState {
  val cleanName = sanitizePlaylistName(name)
  if (id.isBlank() || cleanName.isBlank() || state.playlistById(id) != null) return state
  val playlist =
    LocalPlaylist(
      id = id,
      name = cleanName,
      tracks = dedupeTracks(listOfNotNull(initialTrack)),
      createdAtEpochMs = nowEpochMs,
      updatedAtEpochMs = nowEpochMs,
    )
  return state.copy(playlists = state.playlists + playlist)
}

fun renamePlaylist(
  state: LibraryState,
  playlistId: String,
  name: String,
  nowEpochMs: Long = 0L,
): LibraryState {
  val cleanName = sanitizePlaylistName(name)
  if (cleanName.isBlank()) return state
  return state.copy(
    playlists =
      state.playlists.map { playlist ->
        if (playlist.id == playlistId) {
          playlist.copy(name = cleanName, updatedAtEpochMs = nowEpochMs)
        } else {
          playlist
        }
      }
  )
}

fun deletePlaylist(state: LibraryState, playlistId: String): LibraryState =
  state.copy(playlists = state.playlists.filterNot { it.id == playlistId })

/** Appends [track] at the end; no-op if the playlist already contains it. */
fun addTrackToPlaylist(
  state: LibraryState,
  playlistId: String,
  track: MusicTrack,
  nowEpochMs: Long = 0L,
): LibraryState =
  state.copy(
    playlists =
      state.playlists.map { playlist ->
        if (playlist.id != playlistId || playlist.tracks.any { it.videoId == track.videoId }) {
          playlist
        } else {
          playlist.copy(
            tracks = playlist.tracks + track,
            updatedAtEpochMs = nowEpochMs,
          )
        }
      }
  )

fun removeTrackFromPlaylist(
  state: LibraryState,
  playlistId: String,
  videoId: String,
  nowEpochMs: Long = 0L,
): LibraryState =
  state.copy(
    playlists =
      state.playlists.map { playlist ->
        if (playlist.id != playlistId) {
          playlist
        } else {
          playlist.copy(
            tracks = playlist.tracks.filterNot { it.videoId == videoId },
            updatedAtEpochMs = nowEpochMs,
          )
        }
      }
  )

/**
 * Local library (favorites + playlists) persisted as one JSON file in
 * private app storage (`filesDir/sonora_library/library.json`). No account,
 * no sync, no telemetry: nothing here ever leaves the device.
 *
 * Writes are atomic: the new content goes to a temp file, the previous file
 * is copied to `library.json.bak`, and the temp file is renamed over the
 * main file. On load, a corrupt main file falls back to the backup, and a
 * corrupt backup falls back to an empty library instead of crashing.
 */
class LibraryRepository(context: Context) {

  private val appContext = context.applicationContext
  private val libraryRoot =
    File(appContext.filesDir, LIBRARY_DIR_NAME).apply { mkdirs() }
  private val libraryFile = File(libraryRoot, LIBRARY_FILE_NAME)
  private val backupFile = File(libraryRoot, "$LIBRARY_FILE_NAME.bak")
  private val tempFile = File(libraryRoot, "$LIBRARY_FILE_NAME.tmp")

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val persistMutex = Mutex()
  private val mutationLock = Any()

  private val _state = MutableStateFlow(loadFromDisk())
  val state: StateFlow<LibraryState> = _state.asStateFlow()

  fun toggleFavorite(track: MusicTrack): Boolean {
    val wasFavorite = _state.value.isFavorite(track.videoId)
    mutate { toggleFavorite(it, track) }
    return !wasFavorite
  }

  /** Creates a playlist and returns it, or null if the name is unusable. */
  fun createPlaylist(name: String, initialTrack: MusicTrack? = null): LocalPlaylist? {
    if (sanitizePlaylistName(name).isBlank()) return null
    val id = UUID.randomUUID().toString()
    mutate { createPlaylist(it, id, name, initialTrack, System.currentTimeMillis()) }
    return _state.value.playlistById(id)
  }

  fun renamePlaylist(playlistId: String, name: String) {
    mutate { renamePlaylist(it, playlistId, name, System.currentTimeMillis()) }
  }

  fun deletePlaylist(playlistId: String) {
    mutate { deletePlaylist(it, playlistId) }
  }

  /** Returns true when the track was actually added (not a duplicate). */
  fun addTrackToPlaylist(playlistId: String, track: MusicTrack): Boolean {
    val playlist = _state.value.playlistById(playlistId) ?: return false
    if (playlist.tracks.any { it.videoId == track.videoId }) return false
    mutate { addTrackToPlaylist(it, playlistId, track, System.currentTimeMillis()) }
    return true
  }

  fun removeTrackFromPlaylist(playlistId: String, videoId: String) {
    mutate { removeTrackFromPlaylist(it, playlistId, videoId, System.currentTimeMillis()) }
  }

  private fun mutate(transform: (LibraryState) -> LibraryState) {
    synchronized(mutationLock) {
      _state.value = normalizeLibrary(transform(_state.value))
    }
    scope.launch {
      persistMutex.withLock {
        // Persist the newest snapshot, not the one captured at launch time,
        // so a burst of mutations cannot write an older state last.
        runCatching { writeAtomically(_state.value) }
      }
    }
  }

  private fun loadFromDisk(): LibraryState {
    tempFile.delete()
    return readLibraryFile(libraryFile) ?: readLibraryFile(backupFile) ?: LibraryState()
  }

  private fun readLibraryFile(file: File): LibraryState? {
    if (!file.exists() || file.length() == 0L) return null
    return runCatching {
      val root = JSONObject(file.readText())
      val favorites = parseTracks(root.optJSONArray("favorites"))
      val playlistsArray = root.optJSONArray("playlists")
      val playlists = mutableListOf<LocalPlaylist>()
      if (playlistsArray != null) {
        for (i in 0 until playlistsArray.length()) {
          val obj = playlistsArray.optJSONObject(i) ?: continue
          playlists +=
            LocalPlaylist(
              id = obj.optString("id", ""),
              name = obj.optString("name", ""),
              tracks = parseTracks(obj.optJSONArray("tracks")),
              createdAtEpochMs = obj.optLong("createdAtMs", 0L),
              updatedAtEpochMs = obj.optLong("updatedAtMs", 0L),
            )
        }
      }
      normalizeLibrary(LibraryState(favorites = favorites, playlists = playlists))
    }.getOrNull()
  }

  private fun parseTracks(array: JSONArray?): List<MusicTrack> {
    if (array == null) return emptyList()
    val tracks = mutableListOf<MusicTrack>()
    for (i in 0 until array.length()) {
      val obj = array.optJSONObject(i) ?: continue
      val videoId = obj.optString("videoId", "")
      if (videoId.isBlank()) continue
      tracks +=
        MusicTrack(
          videoId = videoId,
          title = obj.optString("title", "Pista"),
          artist = obj.optString("artist", "YouTube"),
          durationText = obj.optString("durationText", ""),
          durationSeconds = obj.optLong("durationSeconds", 0L),
          thumbnailUrl = obj.optString("thumbnailUrl", ""),
        )
    }
    return tracks
  }

  private fun writeAtomically(state: LibraryState) {
    val root =
      JSONObject().apply {
        put("version", LIBRARY_FORMAT_VERSION)
        put("favorites", tracksToJson(state.favorites))
        put(
          "playlists",
          JSONArray().apply {
            state.playlists.forEach { playlist ->
              put(
                JSONObject().apply {
                  put("id", playlist.id)
                  put("name", playlist.name)
                  put("createdAtMs", playlist.createdAtEpochMs)
                  put("updatedAtMs", playlist.updatedAtEpochMs)
                  put("tracks", tracksToJson(playlist.tracks))
                }
              )
            }
          },
        )
      }
    tempFile.writeText(root.toString())
    if (libraryFile.exists()) {
      runCatching { libraryFile.copyTo(backupFile, overwrite = true) }
    }
    if (!tempFile.renameTo(libraryFile)) {
      // Rename can fail across some filesystems; fall back to a direct copy
      // so the mutation is not silently lost.
      tempFile.copyTo(libraryFile, overwrite = true)
      tempFile.delete()
    }
  }

  private fun tracksToJson(tracks: List<MusicTrack>): JSONArray =
    JSONArray().apply {
      tracks.forEach { track ->
        put(
          JSONObject().apply {
            put("videoId", track.videoId)
            put("title", track.title)
            put("artist", track.artist)
            put("durationText", track.durationText)
            put("durationSeconds", track.durationSeconds)
            put("thumbnailUrl", track.thumbnailUrl)
          }
        )
      }
    }

  companion object {
    const val LIBRARY_DIR_NAME = "sonora_library"
    private const val LIBRARY_FILE_NAME = "library.json"
    private const val LIBRARY_FORMAT_VERSION = 1
  }
}
