package org.melodee.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShuffleMixTest {
    private fun track(id: String, albumId: String = "", artistId: String = "") = Track(
        id = id,
        title = "A song",
        artist = if (artistId.isBlank()) "" else "Artist",
        artistId = artistId,
        albumId = albumId,
        albumTitle = if (albumId.isBlank()) "" else "Release",
        durationMs = 1_000,
        artwork = Artwork.Local(0),
    )

    @Test
    fun `the summary names the selected source`() {
        assertEquals("Everything", ShuffleMix().summary())
        assertEquals("Your favorites", ShuffleMix(ShuffleSource.FAVORITES).summary())
        assertEquals("Your 3-star and up", ShuffleMix(ShuffleSource.MY_RATED, 3).summary())
        assertEquals("Community 5-star and up", ShuffleMix(ShuffleSource.COMMUNITY_RATED, 5).summary())
    }

    @Test
    fun `a disliked track or known release or artist is disallowed`() {
        val index = ListenerIndex(
            dislikedTracks = setOf("t1"),
            dislikedReleases = setOf("release-1"),
            dislikedArtists = setOf("artist-1"),
        )
        assertTrue(index.disallows(track("t1")))
        assertTrue(index.disallows(track("t2", albumId = "release-1")))
        assertTrue(index.disallows(track("t3", artistId = "artist-1")))
        assertFalse(index.disallows(track("t4", albumId = "release-2", artistId = "artist-2")))
        // Unknown context is left to the server-side dislike filters.
        assertFalse(index.disallows(track("t5")))
    }

    @Test
    fun `the rating threshold is inclusive and bounded`() {
        assertEquals(1, ShuffleMix(ShuffleSource.MY_RATED, 1).minRating)
        assertEquals(5, ShuffleMix(ShuffleSource.MY_RATED, 5).minRating)
    }
    @Test
    fun `favorites always receive a continuation with an honest fallback`() {
        assertEquals(
            ShuffleMixMode.SEEDED_CURSOR,
            shuffleMixModeFor(ShuffleSource.FAVORITES, true, true, true),
        )
        assertEquals(
            ShuffleMixMode.RANDOM_FAVORITES,
            shuffleMixModeFor(ShuffleSource.FAVORITES, true, false, true),
        )
        assertEquals(
            ShuffleMixMode.FAVORITES_CURSOR,
            shuffleMixModeFor(ShuffleSource.FAVORITES, true, false, false),
        )
        // A failed cold-start capability probe is not a confirmed old server.
        assertEquals(
            ShuffleMixMode.FAVORITES_CURSOR,
            shuffleMixModeFor(ShuffleSource.FAVORITES, false, false, false),
        )
    }

    @Test
    fun `other sources only continue when seeded paging is confirmed`() {
        assertEquals(
            ShuffleMixMode.SEEDED_CURSOR,
            shuffleMixModeFor(ShuffleSource.EVERYTHING, true, true, true),
        )
        assertEquals(
            ShuffleMixMode.NONE,
            shuffleMixModeFor(ShuffleSource.EVERYTHING, true, false, true),
        )
        assertEquals(
            ShuffleMixMode.NONE,
            shuffleMixModeFor(ShuffleSource.MY_RATED, false, true, true),
        )
    }

    @Test
    fun `cursorless random mode is not exhausted by a null cursor`() {
        val random = ShuffleMixState(
            ShuffleSource.FAVORITES, 4, ShuffleMixMode.RANDOM_FAVORITES,
        )
        assertTrue(random.canContinue)
        val cursor = ShuffleMixState(
            ShuffleSource.FAVORITES, 4, ShuffleMixMode.FAVORITES_CURSOR,
            nextCursor = null,
        )
        assertFalse(cursor.canContinue)
    }

}
