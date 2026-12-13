package org.melodee.android.live.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.melodee.android.live.api.PortableArtistDislikeDto
import org.melodee.android.live.api.PortableArtistFavoriteDto
import org.melodee.android.live.api.PortableArtistRefDto
import org.melodee.android.live.api.PortableDislikeDto
import org.melodee.android.live.api.PortableFavoriteDto
import org.melodee.android.live.api.PortableRatingDto
import org.melodee.android.live.api.PortableReleaseDislikeDto
import org.melodee.android.live.api.PortableReleaseFavoriteDto
import org.melodee.android.live.api.PortableReleasePinDto
import org.melodee.android.live.api.PortableReleaseRefDto
import org.melodee.android.live.api.PortableTrackRefDto
import org.melodee.android.live.api.UserStateDocumentDto

class ListenerIndexTest {
    @Test
    fun `portable state maps every entity and track release identity`() {
        val document = UserStateDocumentDto(
            favorites = listOf(
                PortableFavoriteDto(
                    PortableTrackRefDto(trackId = "t1", releaseId = "r1"),
                ),
            ),
            ratings = listOf(
                PortableRatingDto(
                    PortableTrackRefDto(trackId = "t2", releaseId = "r1"),
                    rating = 5,
                ),
            ),
            dislikes = listOf(PortableDislikeDto(PortableTrackRefDto(trackId = "t3"))),
            releaseFavorites = listOf(
                PortableReleaseFavoriteDto(PortableReleaseRefDto(releaseId = "r1")),
            ),
            releaseDislikes = listOf(
                PortableReleaseDislikeDto(PortableReleaseRefDto(releaseId = "r2")),
            ),
            artistFavorites = listOf(
                PortableArtistFavoriteDto(PortableArtistRefDto(artistId = "a1")),
            ),
            artistDislikes = listOf(
                PortableArtistDislikeDto(PortableArtistRefDto(artistId = "a2")),
            ),
            releasePins = listOf(
                PortableReleasePinDto(PortableReleaseRefDto(releaseId = "r3")),
            ),
        )

        val index = document.toListenerIndex()

        assertTrue(index.trackFavorite("t1"))
        assertEquals(5, index.trackRatings["t2"])
        assertTrue(index.trackDisliked("t3"))
        assertTrue(index.releaseFavorite("r1"))
        assertTrue(index.releaseDisliked("r2"))
        assertTrue(index.artistFavorite("a1"))
        assertTrue(index.artistDisliked("a2"))
        assertTrue("r3" in index.pinnedReleases)
        assertEquals("r1", index.trackReleaseIds["t1"])
        assertEquals(2, index.releaseActivityCounts()["r1"])
        assertFalse(index.releaseDisliked("r1"))
    }
}
