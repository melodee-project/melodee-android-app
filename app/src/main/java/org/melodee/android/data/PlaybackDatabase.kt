package org.melodee.android.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase

/** Legacy row retained by the schema; live queues live in queue_snapshot. */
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

@Entity(tableName = "queue_snapshot")
data class QueueSnapshotEntity(
    @PrimaryKey val accountKey: String,
    val payload: String,
    val updatedAt: Long,
)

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
    entities = [PlaybackBookmark::class, QueueSnapshotEntity::class, PendingPlayEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class PlaybackDatabase : RoomDatabase() {
    abstract fun playbackDao(): PlaybackDao
    abstract fun queueSnapshotDao(): QueueSnapshotDao
    abstract fun pendingPlayDao(): PendingPlayDao
}
