package org.melodee.android.live.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.melodee.android.data.QueueSnapshotDao
import org.melodee.android.data.QueueSnapshotEntity
import org.melodee.android.model.Artwork
import org.melodee.android.model.PlaybackSnapshot
import org.melodee.android.model.QueueContext
import org.melodee.android.model.QueueEntry
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.model.Track
import org.melodee.core.auth.AccountScope

class LiveQueueStoreTest {
    @Test
    fun `a shuffle mix continuation round-trips with the authoritative queue`() = runTest {
        val dao = MemoryQueueSnapshotDao()
        val store = LiveQueueStore(dao, now = { 10L })
        val account = AccountScope("https://music.example", "account-1")
        val mix = ShuffleMixState(ShuffleSource.FAVORITES, 4, "mix-seed", "next-page")
        val track = Track(
            id = "track-1",
            title = "Solar Wind",
            artist = "Aurora",
            albumId = "album-1",
            albumTitle = "Northern Lights",
            durationMs = 198_000,
            artwork = Artwork.Local(0),
        )
        val snapshot = PlaybackSnapshot(
            entries = listOf(QueueEntry("entry-1", track)),
            currentIndex = 0,
            positionMs = 30_000,
            shuffle = false,
            repeatMode = 0,
            shuffleOrder = listOf(0),
            context = QueueContext.RADIO,
            contextId = "shuffle",
            mix = mix,
            updatedAtMillis = 0,
        )

        store.save(account, snapshot)
        val loaded = store.load(account)

        assertEquals(track.id, loaded?.entries?.single()?.track?.id)
        assertEquals(QueueContext.RADIO, loaded?.context)
        assertEquals("shuffle", loaded?.contextId)
        assertEquals(mix, loaded?.mix)
    }

    @Test
    fun `legacy snapshots without a mix remain readable`() = runTest {
        val dao = MemoryQueueSnapshotDao()
        val store = LiveQueueStore(dao, now = { 10L })
        val account = AccountScope("https://music.example", "account-1")
        val track = Track(
            id = "track-1",
            title = "Solar Wind",
            artist = "Aurora",
            albumId = "album-1",
            albumTitle = "Northern Lights",
            durationMs = 198_000,
            artwork = Artwork.Local(0),
        )
        store.save(
            account,
            PlaybackSnapshot(
                entries = listOf(QueueEntry("entry-1", track)),
                currentIndex = 0,
                positionMs = 0,
                shuffle = false,
                repeatMode = 0,
                shuffleOrder = listOf(0),
            ),
        )

        assertNull(store.load(account)?.mix)
    }

    private class MemoryQueueSnapshotDao : QueueSnapshotDao {
        private val rows = mutableMapOf<String, QueueSnapshotEntity>()
        override suspend fun load(accountKey: String): QueueSnapshotEntity? = rows[accountKey]
        override suspend fun save(snapshot: QueueSnapshotEntity) {
            rows[snapshot.accountKey] = snapshot
        }
        override suspend fun delete(accountKey: String) { rows.remove(accountKey) }
        override suspend fun clear() = rows.clear()
    }
}
