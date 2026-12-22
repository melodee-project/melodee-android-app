package org.melodee.android.playback

import androidx.media3.common.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.catalog.LiveMediaItems
import org.melodee.android.live.cache.StreamIdentity
import org.melodee.android.model.Artwork
import org.melodee.android.model.QueueContext
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.model.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueueContextMediaItemTest {
    private fun track() = Track(
        id = "track-1",
        title = "Solar Wind",
        artist = "Aurora",
        albumId = "album-1",
        albumTitle = "Northern Lights",
        durationMs = 198_000,
        artwork = Artwork.Local(0),
    )

    private fun identity() = StreamIdentity(
        serverId = "https://music.example",
        accountId = "account-1",
        trackId = "track-1",
        assetId = "asset-1",
        assetDigest = "digest-1",
        format = "flac",
    )

    private fun playableItem(): MediaItem = LiveMediaItems.mediaItem(track(), identity())

    @Test
    fun `album context is carried in metadata extras and read after resolution`() {
        val item = LiveMediaItems.withQueueContext(playableItem(), QueueContext.ALBUM, "album-1")

        // Request metadata is not relied on across MediaController IPC.
        assertNull(item.requestMetadata.extras)

        val selection = queueContextSelection(listOf(item))
        assertEquals(QueueContext.ALBUM, selection.context)
        assertEquals("album-1", selection.contextId)
    }

    @Test
    fun `resolution rebuilds keep the playlist context`() {
        val source = LiveMediaItems.withQueueContext(
            playableItem(), QueueContext.PLAYLIST, "playlist-9",
        )
        val resolved = LiveMediaItems.mediaItem(track(), identity())
        assertNull(LiveMediaItems.queueContext(resolved))

        val carried = LiveMediaItems.carryQueueContext(source, resolved)
        val selection = queueContextSelection(listOf(carried))
        assertEquals(QueueContext.PLAYLIST, selection.context)
        assertEquals("playlist-9", selection.contextId)
    }

    @Test
    fun `shuffle mix continuation survives metadata resolution`() {
        val mix = ShuffleMixState(ShuffleSource.FAVORITES, 4, ShuffleMixMode.SEEDED_CURSOR, "mix-seed", "next-page")
        val source = LiveMediaItems.withShuffleMix(
            LiveMediaItems.withQueueContext(playableItem(), QueueContext.RADIO, "shuffle"),
            mix,
        )

        val carried = LiveMediaItems.carryQueueContext(source, LiveMediaItems.mediaItem(track(), identity()))

        assertEquals(QueueContext.RADIO, queueContextSelection(listOf(carried)).context)
        assertEquals(mix, LiveMediaItems.shuffleMixState(carried))
    }

    @Test
    fun `manual playback without carried context defaults to manual`() {
        val selection = queueContextSelection(listOf(playableItem()))
        assertEquals(QueueContext.MANUAL, selection.context)
        assertNull(selection.contextId)
        assertTrue(LiveMediaItems.queueContext(playableItem()) == null)
    }
}
