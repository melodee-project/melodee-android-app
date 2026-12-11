package org.melodee.android.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.melodee.android.model.Artwork
import org.melodee.android.model.Track

class OrderedPrefetchQueueTest {
    private fun track(index: Int) = Track(
        id = "track-$index",
        title = "Track $index",
        artist = "Artist",
        albumId = "album-1",
        albumTitle = "Album",
        durationMs = 180_000,
        artwork = Artwork.Local(0),
    )

    private fun tracks() = (0 until 5).map(::track)

    @Test
    fun `shuffle off keeps media item order and the timeline index`() {
        val queue = orderedPrefetchQueue(
            itemCount = 5,
            currentIndex = 2,
            shuffleModeEnabled = false,
            shuffledOrder = listOf(4, 3, 2, 1, 0),
            trackAt = { index -> tracks()[index] },
        )

        assertEquals(listOf("track-0", "track-1", "track-2", "track-3", "track-4"), queue?.tracks?.map { it.id })
        assertEquals(2, queue?.currentIndex)
    }

    @Test
    fun `shuffle on follows the player traversal order and translates the current index`() {
        // The player reports media-item index 1, but in the shuffled order it is
        // the fourth item the planner will traverse.
        val queue = orderedPrefetchQueue(
            itemCount = 5,
            currentIndex = 1,
            shuffleModeEnabled = true,
            shuffledOrder = listOf(3, 0, 4, 1, 2),
            trackAt = { index -> tracks()[index] },
        )

        assertEquals(
            listOf("track-3", "track-0", "track-4", "track-1", "track-2"),
            queue?.tracks?.map { it.id },
        )
        assertEquals(3, queue?.currentIndex)
    }

    @Test
    fun `an incomplete shuffled order is rejected instead of silently unshuffling`() {
        assertNull(
            orderedPrefetchQueue(
                itemCount = 5,
                currentIndex = 1,
                shuffleModeEnabled = true,
                shuffledOrder = listOf(3, 0, 4, 1),
                trackAt = { index -> tracks()[index] },
            ),
        )
    }
}
