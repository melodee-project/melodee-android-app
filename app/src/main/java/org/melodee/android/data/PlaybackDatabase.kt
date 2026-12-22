package org.melodee.android.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction

/** Legacy pre-live bookmark row retained by the schema. */
@Entity(tableName = "playback_bookmark")
data class PlaybackBookmark(
    @PrimaryKey val id: Int = 1,
    val trackIds: String,
    val currentIndex: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeatMode: Int,
    /** Timeline indices in actual shuffle traversal order, not a newly generated order. */
    val shuffleOrder: String = "",
)

@Dao
interface PlaybackDao {
    @Query("SELECT * FROM playback_bookmark WHERE id = 1")
    suspend fun load(): PlaybackBookmark?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(bookmark: PlaybackBookmark)

    @Query("DELETE FROM playback_bookmark")
    suspend fun clear()
}

@Dao
interface QueueSnapshotDao {
    @Query("SELECT * FROM queue_snapshot WHERE accountKey = :accountKey")
    suspend fun load(accountKey: String): QueueSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(snapshot: QueueSnapshotEntity)

    @Query("DELETE FROM queue_snapshot WHERE accountKey = :accountKey")
    suspend fun delete(accountKey: String)

    @Query("DELETE FROM queue_snapshot")
    suspend fun clear()
}

/** Pre-v4 JSON queue blob; read once for upgrade and no longer written. */
@Entity(tableName = "queue_snapshot")
data class QueueSnapshotEntity(
    @PrimaryKey val accountKey: String,
    val payload: String,
    val updatedAt: Long,
)


/**
 * New normalized live-queue storage. One small state row plus one row per queue entry
 * removes the single JSON blob's CursorWindow ceiling and lets a position checkpoint
 * avoid rewriting every Track.
 */
@Entity(tableName = "queue_state")
data class LiveQueueStateEntity(
    @PrimaryKey val accountKey: String,
    val currentIndex: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeatMode: Int,
    val shuffleOrder: String,
    val context: String,
    val contextId: String? = null,
    val mix: String? = null,
    val updatedAt: Long,
)

@Entity(tableName = "queue_item", primaryKeys = ["accountKey", "ordinal"])
data class LiveQueueEntryEntity(
    val accountKey: String,
    val ordinal: Int,
    val entryId: String,
    val track: String,
)

data class LiveQueueLoad(
    val state: LiveQueueStateEntity,
    val entries: List<LiveQueueEntryEntity>,
)

@Dao
abstract class LiveQueueDao {
    @Query("SELECT * FROM queue_state WHERE accountKey = :accountKey")
    abstract suspend fun state(accountKey: String): LiveQueueStateEntity?

    @Query("SELECT * FROM queue_item WHERE accountKey = :accountKey ORDER BY ordinal ASC")
    abstract suspend fun entries(accountKey: String): List<LiveQueueEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertState(state: LiveQueueStateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertEntries(entries: List<LiveQueueEntryEntity>)

    @Query("DELETE FROM queue_item WHERE accountKey = :accountKey")
    abstract suspend fun deleteEntries(accountKey: String)

    @Query("DELETE FROM queue_state WHERE accountKey = :accountKey")
    abstract suspend fun deleteState(accountKey: String)

    @Query("DELETE FROM queue_item WHERE accountKey = :accountKey AND ordinal >= :fromOrdinal")
    abstract suspend fun deleteEntriesFrom(accountKey: String, fromOrdinal: Int)

    @Query("DELETE FROM queue_state")
    abstract suspend fun clearState()

    @Query("DELETE FROM queue_item")
    abstract suspend fun clearEntries()

    @Transaction
    open suspend fun load(accountKey: String): LiveQueueLoad? {
        val state = state(accountKey) ?: return null
        return LiveQueueLoad(state, entries(accountKey))
    }

    @Transaction
    open suspend fun replaceAll(state: LiveQueueStateEntity, entries: List<LiveQueueEntryEntity>) {
        deleteEntries(state.accountKey)
        upsertState(state)
        if (entries.isNotEmpty()) upsertEntries(entries)
    }

    @Transaction
    open suspend fun updateStateOnly(state: LiveQueueStateEntity) {
        upsertState(state)
    }

    @Transaction
    open suspend fun append(state: LiveQueueStateEntity, entries: List<LiveQueueEntryEntity>) {
        upsertState(state)
        if (entries.isNotEmpty()) upsertEntries(entries)
    }

    @Transaction
    open suspend fun clear(accountKey: String) {
        deleteEntries(accountKey)
        deleteState(accountKey)
    }

    @Transaction
    open suspend fun clearAll() {
        clearEntries()
        clearState()
    }
}

/**
 * Durable outbox for reported plays.
 *
 * The event id is generated before dispatch, so retrying after a lost response is
 * an idempotent server replay rather than a second play. Rows are account scoped and
 * deleted only after the server acknowledged the event.
 */
@Entity(tableName = "play_outbox")
data class PendingPlayEntity(
    @PrimaryKey val eventId: String,
    val accountKey: String,
    val trackId: String,
    val playedMs: Long,
    val completion: String,
    val occurredAtMillis: Long,
    val attempts: Int = 0,
    val lastAttemptAtMillis: Long = 0,
)

@Dao
interface PendingPlayDao {
    @Query("SELECT * FROM play_outbox WHERE accountKey = :accountKey ORDER BY occurredAtMillis ASC LIMIT :limit")
    suspend fun pending(accountKey: String, limit: Int = 50): List<PendingPlayEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(play: PendingPlayEntity)

    @Query("UPDATE play_outbox SET attempts = attempts + 1, lastAttemptAtMillis = :now WHERE eventId = :eventId")
    suspend fun markAttempt(eventId: String, now: Long)

    @Query("DELETE FROM play_outbox WHERE eventId = :eventId")
    suspend fun delete(eventId: String)

    @Query("DELETE FROM play_outbox WHERE accountKey = :accountKey")
    suspend fun deleteAccount(accountKey: String)

    @Query("DELETE FROM play_outbox")
    suspend fun clear()
}

@Database(
    entities = [
        PlaybackBookmark::class,
        QueueSnapshotEntity::class,
        LiveQueueStateEntity::class,
        LiveQueueEntryEntity::class,
        PendingPlayEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class PlaybackDatabase : RoomDatabase() {
    abstract fun playbackDao(): PlaybackDao
    abstract fun queueSnapshotDao(): QueueSnapshotDao
    abstract fun liveQueueDao(): LiveQueueDao
    abstract fun pendingPlayDao(): PendingPlayDao
}
