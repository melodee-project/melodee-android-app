package org.melodee.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.melodee.android.model.Artwork
import org.melodee.android.model.Playlist
import org.melodee.android.model.isDynamicPlaylist
import org.melodee.android.model.playlistSubtitle

class PlaylistPresentationTest {
    @Test
    fun `dynamic playlists never present a zero song count`() {
        val dynamic = playlist(kind = "dynamic", entryCount = 0)

        assertEquals("Dynamic playlist", playlistSubtitle(dynamic))
        assertEquals("Dynamic playlist", playlistSubtitle(dynamic, preferDescription = false))
        assertFalse(playlistSubtitle(dynamic).contains("0 songs"))
    }

    @Test
    fun `dynamic playlist descriptions are used only where a description is appropriate`() {
        val dynamic = playlist(kind = "dynamic", entryCount = 0, description = "Fresh every morning")

        assertEquals("Fresh every morning", playlistSubtitle(dynamic))
        assertEquals("Dynamic playlist", playlistSubtitle(dynamic, preferDescription = false))
    }

    @Test
    fun `blank dynamic descriptions fall back to the dynamic label`() {
        val dynamic = playlist(kind = "dynamic", entryCount = 0, description = "   ")

        assertEquals("Dynamic playlist", playlistSubtitle(dynamic))
    }

    @Test
    fun `static playlists keep the loaded entry count`() {
        assertEquals("0 songs", playlistSubtitle(playlist(kind = "static", entryCount = 0)))
        assertEquals("1 song", playlistSubtitle(playlist(kind = "static", entryCount = 1)))
        assertEquals("4 songs", playlistSubtitle(playlist(kind = "static", entryCount = 4)))
        assertTrue(playlist(entryCount = 4).isDynamicPlaylist().not())
    }

    @Test
    fun `dynamic kind comparison is case insensitive`() {
        assertTrue(playlist(kind = "Dynamic", entryCount = 0).isDynamicPlaylist())
        assertEquals("Dynamic playlist", playlistSubtitle(playlist(kind = "DYNAMIC", entryCount = 0)))
    }

    private fun playlist(
        kind: String = "static",
        entryCount: Int,
        description: String? = null,
    ): Playlist = Playlist(
        id = "playlist-1",
        title = "A playlist",
        description = description,
        artwork = Artwork.Remote("https://example.test/artwork"),
        entryCount = entryCount,
        kind = kind,
        visibility = "private",
        owned = true,
        revision = 1,
    )
}
