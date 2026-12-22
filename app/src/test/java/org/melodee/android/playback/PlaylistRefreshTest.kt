package org.melodee.android.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.melodee.android.model.Artwork
import org.melodee.android.model.Album
import org.melodee.android.model.HomeFeed
import org.melodee.android.model.Playlist
import org.melodee.android.model.Track
import org.melodee.core.paging.CursorPageState

class PlaylistRefreshTest {
    @Test
    fun `a refresh applies the first page to playlists and home together`() {
        val old = playlist("playlist-old")
        val state = LibraryUiState(
            home = HomeFeed(playlists = listOf(old)),
            playlists = CursorPageState(items = listOf(old), nextCursor = "old-cursor"),
        )

        val updated = state.withRefreshedPlaylists(
            generation = 2,
            activeGeneration = 2,
            items = listOf(playlist("playlist-new")),
            nextCursor = "next-cursor",
            endReached = false,
        )

        requireNotNull(updated)
        assertEquals(listOf("playlist-new"), updated.playlists.items.map { it.id })
        assertEquals("next-cursor", updated.playlists.nextCursor)
        assertFalse(updated.playlists.loading)
        assertEquals(2L, updated.playlists.generation)
        assertEquals(listOf("playlist-new"), updated.home.playlists.map { it.id })
    }

    @Test
    fun `home receives at most the eight playlists its initial feed requests`() {
        val items = (1..10).map { playlist("playlist-$it") }
        val updated = LibraryUiState().withRefreshedPlaylists(
            generation = 1,
            activeGeneration = 1,
            items = items,
            nextCursor = "more",
            endReached = false,
        )

        requireNotNull(updated)
        assertEquals(10, updated.playlists.items.size)
        assertEquals(8, updated.home.playlists.size)
        assertEquals("playlist-8", updated.home.playlists.last().id)
    }

    @Test
    fun `a superseded refresh cannot overwrite newer playlist state`() {
        val state = LibraryUiState()

        assertNull(
            state.withRefreshedPlaylists(
                generation = 1,
                activeGeneration = 2,
                items = listOf(playlist("playlist-stale")),
                nextCursor = null,
                endReached = true,
            ),
        )
        assertNull(state.withPlaylistRefreshFailure(1, 2, "stale failure"))
    }

    @Test
    fun `a failed refresh preserves the previous rows and the rest of the library`() {
        val old = playlist("playlist-old")
        val albums = CursorPageState<Album>(nextCursor = "album-cursor")
        val state = LibraryUiState(
            playlists = CursorPageState(
                items = listOf(old),
                nextCursor = "playlist-cursor",
                generation = 3,
            ),
            albums = albums,
        )

        val started = state.playlistRefreshStarted(4)
        assertTrue(started.playlists.loading)
        assertEquals(listOf(old), started.playlists.items)

        val failed = started.withPlaylistRefreshFailure(
            generation = 4,
            activeGeneration = 4,
            message = "Could not reach the Melodee server.",
        )

        requireNotNull(failed)
        assertFalse(failed.playlists.loading)
        assertEquals(listOf(old), failed.playlists.items)
        assertEquals("playlist-cursor", failed.playlists.nextCursor)
        assertEquals("Could not reach the Melodee server.", failed.playlists.error)
        assertEquals(albums, failed.albums)
        assertEquals(state.home, failed.home)
    }

    @Test
    fun `home-only refresh cannot erase the count-bearing library chain`() {
        val counted = playlist("dynamic-1").copy(resultCount = 25)
        val state = LibraryUiState(
            playlists = CursorPageState(items = listOf(counted), nextCursor = "playlist-cursor"),
            home = HomeFeed(playlists = listOf(counted)),
        )

        val updated = state.withRefreshedHomePlaylists(listOf(playlist("fresh")))

        assertEquals(listOf("dynamic-1"), updated.playlists.items.map { it.id })
        assertEquals(25, updated.playlists.items.single().resultCount)
        assertEquals("playlist-cursor", updated.playlists.nextCursor)
        assertEquals(listOf("fresh"), updated.home.playlists.map { it.id })
    }

    @Test
    fun `a listener-state change removes stale list counts instead of relabelling them`() {
        val counted = playlist("dynamic-1").copy(resultCount = 25, hasMoreMatches = true)
        val static = playlist("static-1").copy(kind = "static", resultCount = null)
        val state = LibraryUiState(
            playlists = CursorPageState(items = listOf(counted, static)),
            home = HomeFeed(playlists = listOf(counted)),
            selectedPlaylist = counted,
        )

        val invalidated = state.invalidateDynamicPlaylistCounts()

        assertNull(invalidated.playlists.items.first().resultCount)
        assertFalse(invalidated.playlists.items.first().hasMoreMatches)
        assertNull(invalidated.selectedPlaylist?.resultCount)
        assertNull(invalidated.home.playlists.single().resultCount)
        assertEquals("static", invalidated.playlists.items.last().kind)
    }

    @Test
    fun `playback reuses only the matching open playlist evaluation`() {
        val track = track("track-1")
        val open = LibraryUiState(
            selectedPlaylist = playlist("playlist-1"),
            selectedPlaylistTracks = listOf(track),
        )

        assertEquals(listOf(track), open.playlistTracksForPlayback("playlist-1"))
        assertNull(open.playlistTracksForPlayback("playlist-2"))
        assertNull(
            open.copy(selectedPlaylistTracks = emptyList())
                .playlistTracksForPlayback("playlist-1"),
        )
    }

    @Test
    fun `generation tokens only accept the newest refresh`() {
        val generations = PlaylistRefreshGeneration()
        val first = generations.next()
        val second = generations.next()

        assertEquals(1L, first)
        assertEquals(2L, second)
        assertFalse(generations.isCurrent(first))
        assertTrue(generations.isCurrent(second))
    }

    private fun playlist(id: String): Playlist = Playlist(
        id = id,
        title = "Playlist $id",
        description = null,
        artwork = Artwork.Remote("https://example.test/artwork"),
        entryCount = 0,
        kind = "dynamic",
        visibility = "public",
        owned = false,
        revision = 1,
    )

    private fun track(id: String): Track = Track(
        id = id,
        title = "Song $id",
        artist = "Artist",
        albumId = "album-1",
        albumTitle = "Album",
        durationMs = 180_000,
        artwork = Artwork.Remote("https://example.test/track-artwork"),
    )
}
