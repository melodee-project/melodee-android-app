package org.melodee.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.melodee.android.model.Album
import org.melodee.android.model.Artist
import org.melodee.android.model.Artwork
import org.melodee.android.model.HomeFeed
import org.melodee.android.model.Playlist
import org.melodee.android.model.SearchResults
import org.melodee.android.model.Track
import org.melodee.android.playback.LibraryUiState
import org.melodee.android.playback.withTrackFavorite
import org.melodee.core.paging.CursorPageState

class FavoriteStateTest {
    private fun track(id: String = "track-1", favorite: Boolean = false) = Track(
        id = id,
        title = "Solar Wind",
        artist = "Aurora",
        albumId = "album-1",
        albumTitle = "Northern Lights",
        durationMs = 198_000,
        artwork = Artwork.Local(0),
        favorite = favorite,
    )

    private val album = Album(
        id = "album-1", title = "Northern Lights", artist = "Aurora", artistId = "artist-1",
        originalYear = 2024, kind = "album", classification = "album", artwork = Artwork.Local(0),
        trackCount = 1,
    )
    private val playlist = Playlist(
        id = "playlist-1", title = "Night drive", description = null, artwork = Artwork.Local(0),
        entryCount = 1, kind = "playlist", visibility = "private", owned = true, revision = 1,
    )
    private val artist = Artist(
        id = "artist-1", name = "Aurora", artwork = Artwork.Local(0),
        releaseCount = 1, trackCreditCount = 1,
    )

    @Test
    fun `heart state comes from the authoritative track not the favorites page`() {
        assertTrue(nowPlayingLiked(track(favorite = true)))
        assertFalse(nowPlayingLiked(track(favorite = false)))
    }

    @Test
    fun `favorites-only track toggles back on after an unfavorite`() {
        val target = track(favorite = true)
        val state = LibraryUiState(favorites = CursorPageState(items = listOf(target)))

        val unliked = state.withTrackFavorite(target, false)
        val reliked = unliked.withTrackFavorite(target, true)

        assertFalse(unliked.favoriteState(target))
        assertTrue(reliked.favoriteState(target))
        assertEquals(listOf("track-1"), reliked.favorites.items.map { it.id })
    }

    @Test
    fun `unfavorite updates every loaded view in place and preserves detail selections`() {
        val target = track(favorite = true)
        val other = track(id = "track-2")
        val state = LibraryUiState(
            favorites = CursorPageState(items = listOf(target, other)),
            tracks = CursorPageState(items = listOf(target)),
            selectedAlbumTracks = listOf(target),
            selectedPlaylistTracks = listOf(target),
            home = HomeFeed(recentTracks = listOf(target)),
            search = SearchResults(tracks = listOf(target)),
            selectedAlbum = album,
            selectedPlaylist = playlist,
            selectedArtist = artist,
        )

        val updated = state.withTrackFavorite(target, false)

        assertEquals(listOf("track-2"), updated.favorites.items.map { it.id })
        assertEquals(false, updated.trackFavoriteOverrides["track-1"])
        // The dialog opens with the pre-toggle row snapshot; after unfavoriting from
        // Favorites the row is gone, so that snapshot must not resurrect "Favorited".
        assertFalse(updated.favoriteState(target))
        assertFalse(updated.tracks.items.single().favorite)
        assertFalse(updated.selectedAlbumTracks.single().favorite)
        assertFalse(updated.selectedPlaylistTracks.single().favorite)
        assertFalse(updated.home.recentTracks.single().favorite)
        assertFalse(updated.search.tracks.single().favorite)
        assertSame(album, updated.selectedAlbum)
        assertSame(playlist, updated.selectedPlaylist)
        assertSame(artist, updated.selectedArtist)
        assertEquals("track-1", state.favorites.items.first().id)
    }

    @Test
    fun `favoriting a detail track adds it to favorites and updates summaries`() {
        val target = track(favorite = false)
        val state = LibraryUiState(
            selectedAlbumTracks = listOf(target),
            selectedPlaylistTracks = listOf(target),
            home = HomeFeed(recentTracks = listOf(target)),
            search = SearchResults(tracks = listOf(target)),
            tracks = CursorPageState(items = listOf(target)),
        )

        val updated = state.withTrackFavorite(target, true)

        assertEquals(listOf("track-1"), updated.favorites.items.map { it.id })
        assertTrue(updated.favoriteState(target))
        assertTrue(updated.favorites.items.single().favorite)
        assertTrue(updated.selectedAlbumTracks.single().favorite)
        assertTrue(updated.selectedPlaylistTracks.single().favorite)
        assertTrue(updated.home.recentTracks.single().favorite)
        assertTrue(updated.search.tracks.single().favorite)
        assertTrue(updated.tracks.items.single().favorite)
    }
}
