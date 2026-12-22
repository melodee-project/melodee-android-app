package org.melodee.android

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.data.PlaybackDatabase
import org.melodee.android.live.data.LiveQueueStore
import org.melodee.android.model.Artwork
import org.melodee.android.model.PlaybackSnapshot
import org.melodee.android.model.QueueContext
import org.melodee.android.model.QueueEntry
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.model.Track
import org.melodee.core.auth.AccountScope

/** Real Room rows, 1,200 Tracks, and a noisy main-looper probe; fixture data only. */
@RunWith(AndroidJUnit4::class)
class LargeQueuePersistenceTest {
    private lateinit var database: PlaybackDatabase
    private lateinit var store: LiveQueueStore
    private val account = AccountScope("https://music.example", "account-large")

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        database = Room.inMemoryDatabaseBuilder(context, PlaybackDatabase::class.java).build()
        store = LiveQueueStore(database.queueSnapshotDao(), database.liveQueueDao())
    }

    @After fun tearDown() {
        database.close()
    }

    @Test fun twelveHundredEntriesRestoreWithoutABlobOrMainThreadWrite() {
        val mix = ShuffleMixState(
            ShuffleSource.FAVORITES, 4, ShuffleMixMode.RANDOM_FAVORITES,
        )
        val entries = (1..1_200).map { index ->
            QueueEntry(
                entryId = "entry-$index",
                track = Track(
                    id = "track-$index",
                    title = "Long Queue Track $index",
                    artist = "Fixture Artist",
                    albumId = "album-$index",
                    albumTitle = "Fixture Release",
                    durationMs = 240_000,
                    artwork = Artwork.Local(0),
                    assetId = "asset-$index",
                    assetDigest = "digest-$index",
                ),
            )
        }
        val snapshot = PlaybackSnapshot(
            entries = entries,
            currentIndex = 900,
            positionMs = 42_000,
            shuffle = false,
            repeatMode = 0,
            shuffleOrder = entries.indices.toList(),
            context = QueueContext.RADIO,
            contextId = "shuffle",
            mix = mix,
        )
        val maxGap = AtomicLong(0)
        val last = AtomicLong(SystemClock.uptimeMillis())
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val main = Handler(Looper.getMainLooper())
        val heartbeat = object : Runnable {
            override fun run() {
                val now = SystemClock.uptimeMillis()
                maxGap.accumulateAndGet(now - last.getAndSet(now)) { a, b -> maxOf(a, b) }
                if (running.get()) main.postDelayed(this, 25)
            }
        }
        main.post(heartbeat)
        try {
            runBlocking { store.save(account, snapshot) }
            val restored = runBlocking { store.load(account) }
            assertEquals(1_200, restored?.entries?.size)
            assertEquals("track-1200", restored?.entries?.last()?.track?.id)
            assertEquals(900, restored?.currentIndex)
            assertEquals(mix, restored?.mix)
        } finally {
            running.set(false)
        }
        android.util.Log.i("MelodeeTest", "large-queue persistence main-looper max gap ${maxGap.get()}ms")
        assertTrue("main looper stalled for ${maxGap.get()}ms", maxGap.get() < 750)
    }
}
