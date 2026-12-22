package org.melodee.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.melodee.android.model.Artwork
import org.melodee.android.model.Playlist
import org.melodee.android.model.PlaylistCount
import org.melodee.android.model.addablePlaylists
import org.melodee.android.model.homePlaylists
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
    fun `dynamic playlists show the bounded evaluated count for their revision`() {
        val dynamic = playlist(kind = "dynamic", entryCount = 0, revision = 4)

        assertEquals(
            "25 songs",
            playlistSubtitle(
                dynamic,
                preferDescription = false,
                count = PlaylistCount(revision = 4, count = 25),
            ),
        )
        assertEquals(
            "25+ songs",
            playlistSubtitle(
                dynamic,
                preferDescription = false,
                count = PlaylistCount(revision = 4, count = 25, hasMoreMatches = true),
            ),
        )
        assertEquals(
            "1 song",
            playlistSubtitle(
                dynamic,
                preferDescription = false,
                count = PlaylistCount(revision = 4, count = 1),
            ),
        )
        // A count from an older revision must not label the current definition.
        assertEquals(
            "Dynamic playlist",
            playlistSubtitle(
                dynamic,
                preferDescription = false,
                count = PlaylistCount(revision = 3, count = 25),
            ),
        )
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

    @Test
    fun `home playlists prefer owned then shared then dynamic and hide when empty`() {
        val ownedStatic = playlist(id = "owned-static")
        val sharedStatic = playlist(id = "shared-static", owned = false)
        val ownedDynamic = playlist(id = "owned-dynamic", kind = "dynamic", entryCount = 0)
        val sharedDynamic = playlist(id = "shared-dynamic", kind = "dynamic", owned = false, entryCount = 0)

        assertEquals(
            listOf("owned-static", "shared-static"),
            homePlaylists(listOf(sharedDynamic, ownedDynamic, sharedStatic, ownedStatic)).map { it.id },
        )
        assertEquals(
            listOf("owned-dynamic", "shared-dynamic"),
            homePlaylists(listOf(sharedDynamic, ownedDynamic)).map { it.id },
        )
        assertTrue(homePlaylists(emptyList()).isEmpty())
    }

    @Test
    fun `only owned static or concert playlists accept an added entry`() {
        val ownedStatic = playlist(id = "owned-static")
        val ownedDynamic = playlist(id = "owned-dynamic", kind = "dynamic", entryCount = 0)
        val sharedStatic = playlist(id = "shared-static", owned = false)
        val concert = playlist(id = "concert", kind = "concert")
        assertEquals(
            listOf("owned-static", "concert"),
            addablePlaylists(listOf(ownedStatic, ownedDynamic, sharedStatic, concert)).map { it.id },
        )
    }

    @Test
    fun `home playlists never duplicate a row`() {
        val one = playlist(id = "one")
        assertEquals(listOf("one"), homePlaylists(listOf(one, one)).map { it.id })
    }

    private fun playlist(
        id: String = "playlist-1",
        kind: String = "static",
        entryCount: Int = 1,
        description: String? = null,
        owned: Boolean = true,
        revision: Long = 1,
    ): Playlist = Playlist(
        id = id,
        title = "A playlist",
        description = description,
        artwork = Artwork.Remote("https://example.test/artwork"),
        entryCount = entryCount,
        kind = kind,
        visibility = if (owned) "private" else "public",
        owned = owned,
        revision = revision,
    )
}
