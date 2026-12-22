package org.melodee.android.live.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.melodee.android.data.LiveQueueDao
import org.melodee.android.data.LiveQueueEntryEntity
import org.melodee.android.data.LiveQueueStateEntity
import org.melodee.android.data.QueueSnapshotDao
import org.melodee.android.data.QueueSnapshotEntity
import org.melodee.android.model.Artwork
import org.melodee.android.model.PlaybackSnapshot
import org.melodee.android.model.QueueContext
import org.melodee.android.model.QueueEntry
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.model.Track
import org.melodee.core.auth.AccountScope

class LiveQueueStoreTest {
    private val account = AccountScope("https://music.example", "account-1")

    @Test
    fun `a shuffle mix continuation round-trips with the authoritative queue`() = runTest {
        val live = FakeLiveQueueDao()
        val store = LiveQueueStore(FakeLegacyDao(), live, now = { 10L })
        val mix = ShuffleMixState(
            ShuffleSource.FAVORITES, 4, ShuffleMixMode.FAVORITES_CURSOR,
            seed = null, nextCursor = "next-page",
        )
        val track = track("track-1")
        store.save(account, snapshot(listOf(track), mix = mix))

        val loaded = store.load(account)

        assertEquals(track.id, loaded?.entries?.single()?.track?.id)
        assertEquals(QueueContext.RADIO, loaded?.context)
        assertEquals("shuffle", loaded?.contextId)
        assertEquals(mix, loaded?.mix)
    }

    @Test
    fun `legacy snapshots without a mode infer seeded paging`() = runTest {
        val legacy = FakeLegacyDao()
        val store = LiveQueueStore(legacy, FakeLiveQueueDao(), now = { 10L })
        val key = accountKey(account)
        legacy.rows[key] = QueueSnapshotEntity(
            accountKey = key,
            payload = """
                {"entries":[{"entryId":"entry-1","track":{
                  "id":"track-1","title":"Solar Wind","artist":"Aurora","albumId":"album-1",
                  "albumTitle":"Northern Lights","durationMs":198000,"trackNumber":1,
                  "artworkUrl":null}}],
                 "currentIndex":0,"positionMs":0,"shuffle":false,"repeatMode":0,
                 "shuffleOrder":[0],"context":"RADIO","contextId":"shuffle",
                 "mix":{"source":"FAVORITES","minRating":4,"seed":"seed","nextCursor":"next"},
                 "updatedAtMillis":10}
            """.trimIndent(),
            updatedAt = 10,
        )

        val loaded = store.load(account)

        assertEquals(1, loaded?.entries?.size)
        assertEquals(ShuffleMixMode.SEEDED_CURSOR, loaded?.mix?.mode)
        assertTrue(loaded?.mix?.canContinue == true)
    }

    @Test
    fun `twelve hundred tracks are one small row each and survive round-trip`() = runTest {
        val live = FakeLiveQueueDao()
        val store = LiveQueueStore(FakeLegacyDao(), live, now = { 10L })
        val entries = (1..1_200).map { track("track-$it") }

        store.save(account, snapshot(entries))
        val loaded = store.load(account)

        assertEquals(1_200, loaded?.entries?.size)
        assertEquals("track-1200", loaded?.entries?.last()?.track?.id)
        assertEquals(1_200, live.entries.size)
    }

    @Test
    fun `a position checkpoint updates metadata without rewriting rows`() = runTest {
        val live = FakeLiveQueueDao()
        val store = LiveQueueStore(FakeLegacyDao(), live, now = { 10L })
        val entries = (1..1_200).map { track("track-$it") }
        store.save(account, snapshot(entries, position = 10))
        val rowWrites = live.entryWrites

        store.save(account, snapshot(entries, position = 20))

        assertEquals(rowWrites, live.entryWrites)
        assertEquals(20L, live.state?.positionMs)
        assertEquals(1_200, live.entries.size)
    }

    @Test
    fun `appending a page writes only the new rows`() = runTest {
        val live = FakeLiveQueueDao()
        val store = LiveQueueStore(FakeLegacyDao(), live, now = { 10L })
        val first = (1..100).map { track("track-$it") }
        store.save(account, snapshot(first))
        val firstWrites = live.entryWrites

        store.save(account, snapshot(first + (101..200).map { track("track-$it") }))

        assertEquals(firstWrites + 100, live.entryWrites)
        assertEquals(200, live.entries.size)
    }

    @Test
    fun `a throwing load degrades to no snapshot`() = runTest {
        val live = FakeLiveQueueDao().apply { failLoad = true }
        val store = LiveQueueStore(FakeLegacyDao(), live, now = { 10L })

        assertNull(store.load(account))
    }

    @Test
    fun `legacy rows are read but not used when normalized state exists`() = runTest {
        val live = FakeLiveQueueDao()
        val legacy = FakeLegacyDao()
        val store = LiveQueueStore(legacy, live, now = { 10L })
        store.save(account, snapshot(listOf(track("normalized"))))
        legacy.rows[accountKey(account)] = QueueSnapshotEntity(
            accountKey = accountKey(account), payload = "{}", updatedAt = 1,
        )

        assertEquals("normalized", store.load(account)?.entries?.single()?.track?.id)
    }

    private fun track(id: String) = Track(
        id = id,
        title = "Song $id",
        artist = "Aurora",
        albumId = "album-1",
        albumTitle = "Northern Lights",
        durationMs = 198_000,
        artwork = Artwork.Local(0),
    )

    private fun snapshot(
        tracks: List<Track>,
        mix: ShuffleMixState? = null,
        position: Long = 0,
    ) = PlaybackSnapshot(
        entries = tracks.mapIndexed { index, track -> QueueEntry("entry-$index", track) },
        currentIndex = 0,
        positionMs = position,
        shuffle = false,
        repeatMode = 0,
        shuffleOrder = tracks.indices.toList(),
        context = QueueContext.RADIO,
        contextId = "shuffle",
        mix = mix,
        updatedAtMillis = 0,
    )

    private class FakeLegacyDao : QueueSnapshotDao {
        val rows = mutableMapOf<String, QueueSnapshotEntity>()
        override suspend fun load(accountKey: String): QueueSnapshotEntity? = rows[accountKey]
        override suspend fun save(snapshot: QueueSnapshotEntity) { rows[snapshot.accountKey] = snapshot }
        override suspend fun delete(accountKey: String) { rows.remove(accountKey) }
        override suspend fun clear() = rows.clear()
    }

    private class FakeLiveQueueDao : LiveQueueDao() {
        var state: LiveQueueStateEntity? = null
        val entries = mutableListOf<LiveQueueEntryEntity>()
        var entryWrites = 0
        var failLoad = false

        override suspend fun state(accountKey: String): LiveQueueStateEntity? {
            if (failLoad) throw IllegalStateException("corrupt")
            return state
        }

        override suspend fun entries(accountKey: String): List<LiveQueueEntryEntity> {
            if (failLoad) throw IllegalStateException("corrupt")
            return entries.toList()
        }

        override suspend fun upsertState(state: LiveQueueStateEntity) { this.state = state }
        override suspend fun upsertEntries(entries: List<LiveQueueEntryEntity>) {
            entryWrites += entries.size
            entries.forEach { newRow ->
                this.entries.removeAll { it.accountKey == newRow.accountKey && it.ordinal == newRow.ordinal }
                this.entries += newRow
            }
            this.entries.sortBy { it.ordinal }
        }
        override suspend fun deleteEntries(accountKey: String) { entries.removeAll { it.accountKey == accountKey } }
        override suspend fun deleteState(accountKey: String) { state = null }
        override suspend fun deleteEntriesFrom(accountKey: String, fromOrdinal: Int) {
            entries.removeAll { it.accountKey == accountKey && it.ordinal >= fromOrdinal }
        }
        override suspend fun clearState() { state = null }
        override suspend fun clearEntries() = entries.clear()
    }
}
