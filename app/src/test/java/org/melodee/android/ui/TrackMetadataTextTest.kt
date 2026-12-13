package org.melodee.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.melodee.android.model.Album
import org.melodee.android.model.Artwork
import org.melodee.android.model.Track

class TrackMetadataTextTest {
    private fun track(
        artist: String = "",
        album: String = "",
        releaseYear: Int = 0,
    ) = Track(
        id = "track-1",
        title = "Solar Wind",
        artist = artist,
        albumId = "release-1",
        albumTitle = album,
        releaseYear = releaseYear,
        durationMs = 198_000,
        artwork = Artwork.Local(1),
    )

    @Test fun `artist release and year are all shown when known`() {
        assertEquals(
            "Aurora · Northern Lights · 2024",
            trackSupportingText(track(artist = "Aurora", album = "Northern Lights", releaseYear = 2024)),
        )
    }

    @Test fun `artist is preferred when the API provided one`() {
        assertEquals("Aurora", trackSupportingText(track(artist = "Aurora")))
    }

    @Test fun `release is used when only release context is known`() {
        assertEquals("Northern Lights", trackSupportingText(track(album = "Northern Lights")))
    }

    @Test fun `year is appended without duplicating the artist and release`() {
        assertEquals("Aurora · 2024", trackSupportingText(track(artist = "Aurora", releaseYear = 2024)))
    }

    @Test fun `a bare track summary shows no fabricated brand or artist`() {
        assertNull(trackSupportingText(track()))
    }

    @Test fun `a release shows its artist and year`() {
        val album = Album(
            id = "release-1",
            title = "Northern Lights",
            artist = "Aurora",
            artistId = "artist-1",
            originalYear = 2024,
            kind = "album",
            classification = "studio",
            artwork = Artwork.Local(1),
            trackCount = 9,
        )
        assertEquals("Aurora · 2024", releaseSupportingText(album))
    }

    @Test fun `a release omits an unknown year`() {
        val album = Album(
            id = "release-1",
            title = "Northern Lights",
            artist = "Aurora",
            artistId = "artist-1",
            originalYear = 0,
            kind = "album",
            classification = "studio",
            artwork = Artwork.Local(1),
            trackCount = 9,
        )
        assertEquals("Aurora", releaseSupportingText(album))
    }

    @Test fun `counts use the singular form for one item`() {
        assertEquals("1 song", countLabel(1, "song"))
        assertEquals("2 songs", countLabel(2, "song"))
        assertEquals("1 album", countLabel(1, "album"))
    }
}
