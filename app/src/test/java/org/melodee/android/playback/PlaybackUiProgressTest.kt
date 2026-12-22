package org.melodee.android.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.melodee.android.model.Artwork
import org.melodee.android.model.Track

class PlaybackUiProgressTest {
    @Test fun `a position tick keeps the large queue and order instances intact`() {
        val tracks = (1..1_200).map { index ->
            Track(
                id = "track-$index", title = "Song $index", artist = "Artist",
                albumId = "album", albumTitle = "Album", durationMs = 180_000,
                artwork = Artwork.Local(0),
            )
        }
        val order = tracks.indices.toList()
        val initial = PlaybackUiState(
            connected = true,
            queue = tracks,
            queueOrder = order,
            currentIndex = 900,
            positionMs = 1_000,
            isPlaying = true,
        )

        val ticked = initial.withPlaybackProgress(
            isPlaying = true,
            isBuffering = false,
            positionMs = 1_250,
            durationMs = 180_000,
        )

        assertSame(tracks, ticked.queue)
        assertSame(order, ticked.queueOrder)
        assertEquals(1_250L, ticked.positionMs)
        assertEquals(900, ticked.currentIndex)
    }
}
