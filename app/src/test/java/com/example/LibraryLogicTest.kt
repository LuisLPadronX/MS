package com.example

import com.example.data.library.LibraryState
import com.example.data.library.LocalPlaylist
import com.example.data.library.addTrackToPlaylist
import com.example.data.library.createPlaylist
import com.example.data.library.deletePlaylist
import com.example.data.library.normalizeLibrary
import com.example.data.library.removeTrackFromPlaylist
import com.example.data.library.renamePlaylist
import com.example.data.library.sanitizePlaylistName
import com.example.data.library.toggleFavorite
import com.example.data.model.MusicTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryLogicTest {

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
  fun toggleFavoriteAddsNewestFirstAndRemoves() {
    var state = LibraryState()
    state = toggleFavorite(state, track("a"))
    state = toggleFavorite(state, track("b"))
    assertEquals(listOf("b", "a"), state.favorites.map { it.videoId })
    state = toggleFavorite(state, track("a"))
    assertEquals(listOf("b"), state.favorites.map { it.videoId })
  }

  @Test
  fun createPlaylistSanitizesNameAndRejectsBlankOrDuplicateId() {
    var state = createPlaylist(LibraryState(), "p1", "  Noche   larga ", track("a"), 10L)
    assertEquals("Noche larga", state.playlists.single().name)
    assertEquals(listOf("a"), state.playlists.single().tracks.map { it.videoId })
    state = createPlaylist(state, "p1", "Otra")
    assertEquals(1, state.playlists.size)
    state = createPlaylist(state, "p2", "   ")
    assertEquals(1, state.playlists.size)
  }

  @Test
  fun sanitizePlaylistNameCapsLength() {
    assertEquals(60, sanitizePlaylistName("x".repeat(90)).length)
    assertEquals("", sanitizePlaylistName("   "))
  }

  @Test
  fun addToPlaylistAppendsInOrderAndDedupesByVideoId() {
    var state = createPlaylist(LibraryState(), "p1", "Lista")
    state = addTrackToPlaylist(state, "p1", track("a"))
    state = addTrackToPlaylist(state, "p1", track("b"))
    state = addTrackToPlaylist(state, "p1", track("a"))
    state = addTrackToPlaylist(state, "missing", track("c"))
    assertEquals(listOf("a", "b"), state.playlists.single().tracks.map { it.videoId })
  }

  @Test
  fun renameRemoveAndDeletePlaylist() {
    var state = createPlaylist(LibraryState(), "p1", "Lista", track("a"))
    state = addTrackToPlaylist(state, "p1", track("b"))
    state = renamePlaylist(state, "p1", "  Renombrada ")
    assertEquals("Renombrada", state.playlists.single().name)
    state = renamePlaylist(state, "p1", "   ")
    assertEquals("Renombrada", state.playlists.single().name)
    state = removeTrackFromPlaylist(state, "p1", "a")
    assertEquals(listOf("b"), state.playlists.single().tracks.map { it.videoId })
    state = deletePlaylist(state, "p1")
    assertTrue(state.playlists.isEmpty())
  }

  @Test
  fun normalizeRepairsCorruptLibrary() {
    val corrupt =
      LibraryState(
        favorites = listOf(track("a"), track("a"), track(""), track("b")),
        playlists =
          listOf(
            LocalPlaylist(
              id = "p1",
              name = "  Una  ",
              tracks = listOf(track("x"), track("x"), track("y")),
            ),
            LocalPlaylist(id = "p1", name = "Duplicada"),
            LocalPlaylist(id = "", name = "Sin id"),
            LocalPlaylist(id = "p2", name = "   "),
          ),
      )
    val normalized = normalizeLibrary(corrupt)
    assertEquals(listOf("a", "b"), normalized.favorites.map { it.videoId })
    assertEquals(1, normalized.playlists.size)
    assertEquals("Una", normalized.playlists.single().name)
    assertEquals(listOf("x", "y"), normalized.playlists.single().tracks.map { it.videoId })
  }
}
