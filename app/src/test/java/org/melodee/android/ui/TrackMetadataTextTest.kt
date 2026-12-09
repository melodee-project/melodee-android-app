package org.melodee.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.melodee.android.model.Artwork
import org.melodee.android.model.Track

class TrackMetadataTextTest {
    private fun track(artist: String = "", album: String = "") = Track(
        id = "track-1",
        title = "Solar Wind",
        artist = artist,
        albumId = "release-1",
        albumTitle = album,
        durationMs = 198_000,
        artwork = Artwork.Local(1),
    )

    @Test fun `artist is preferred when the API provided one`() {
        assertEquals("Aurora", trackSupportingText(track(artist = "Aurora", album = "Northern Lights")))
    }

    @Test fun `release is used when only release context is known`() {
        assertEquals("Northern Lights", trackSupportingText(track(album = "Northern Lights")))
    }

    @Test fun `a bare track summary shows no fabricated brand or artist`() {
        assertNull(trackSupportingText(track()))
    }

    @Test fun `counts use the singular form for one item`() {
        assertEquals("1 song", countLabel(1, "song"))
        assertEquals("2 songs", countLabel(2, "song"))
        assertEquals("1 album", countLabel(1, "album"))
    }
}
