package org.melodee.android.live.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import org.melodee.android.R
import org.melodee.android.data.LiveQueueDao
import org.melodee.android.data.LiveQueueEntryEntity
import org.melodee.android.data.LiveQueueStateEntity
import org.melodee.android.data.QueueSnapshotDao
import org.melodee.android.data.QueueSnapshotEntity
import org.melodee.android.live.api.MelodeeJson
import org.melodee.android.model.Artwork
import org.melodee.android.model.PlaybackSnapshot
import org.melodee.android.model.QueueContext
import org.melodee.android.model.QueueEntry
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.model.Track
import org.melodee.core.auth.AccountScope

/** No token, e-mail or transport URL enters this key. */
fun accountKey(account: AccountScope): String = "${account.serverId}|${account.accountId}"

/**
 * Account-scoped durable queue. Transport URLs and credentials are never stored;
 * playback re-resolves the current preferred asset by stable Track id when bytes are
 * needed, and the ETag validator guards any resumed range.
 *
 * Live queues use one small state row plus one row per entry. The legacy JSON blob is
 * still decoded for upgrades, but no new save writes it: a 1,200-Track queue cannot
 * hit SQLite's per-row CursorWindow ceiling, and a position checkpoint updates only the
 * small state row. All encoding and database work runs on IO.
 */
class LiveQueueStore(
    private val legacyDao: QueueSnapshotDao,
    private val liveDao: LiveQueueDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val writeMutex = Mutex()
    private val savedEntries = HashMap<String, List<QueueEntry>>()

    suspend fun save(account: AccountScope, snapshot: PlaybackSnapshot) {
        val key = accountKey(account)
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                val state = snapshot.toState(key)
                val entries = snapshot.entries.toList()
                val previous = savedEntries[key]
                when {
                    previous == null -> liveDao.replaceAll(state, rows(key, entries, 0))
                    previous == entries -> liveDao.updateStateOnly(state)
                    isAppend(previous, entries) ->
                        liveDao.append(state, rows(key, entries.drop(previous.size), previous.size))
                    else -> liveDao.replaceAll(state, rows(key, entries, 0))
                }
                savedEntries[key] = entries
                // The normalized rows are now authoritative. A failed legacy cleanup
                // leaves an unused old blob but cannot corrupt the new state.
                try {
                    legacyDao.delete(key)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Best effort cleanup.
                }
            }
        }
    }

    suspend fun load(account: AccountScope): PlaybackSnapshot? {
        val key = accountKey(account)
        return writeMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val live = try {
                        liveDao.load(key)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (live != null) {
                        val decoded = live.decode()
                        if (decoded != null) {
                            savedEntries[key] = decoded.entries
                        }
                        return@withContext decoded
                    }
                    val legacy = try {
                        legacyDao.load(key)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    } ?: return@withContext null
                    decodeLegacy(legacy)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    suspend fun clear(account: AccountScope) {
        val key = accountKey(account)
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    liveDao.clear(key)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A later save replaces it; clearing must not crash sign-out.
                }
                try {
                    legacyDao.delete(key)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Best effort.
                }
                savedEntries.remove(key)
            }
        }
    }

    suspend fun clearAll() {
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    liveDao.clearAll()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Best effort.
                }
                try {
                    legacyDao.clear()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Best effort.
                }
                savedEntries.clear()
            }
        }
    }

    private suspend fun PlaybackSnapshot.toState(key: String): LiveQueueStateEntity =
        LiveQueueStateEntity(
            accountKey = key,
            currentIndex = currentIndex.coerceAtLeast(0),
            positionMs = positionMs.coerceAtLeast(0),
            shuffle = shuffle,
            repeatMode = repeatMode,
            shuffleOrder = MelodeeJson.encodeToString(
                ListSerializer(Int.serializer()), shuffleOrder,
            ),
            context = context.name,
            contextId = contextId,
            mix = mix?.let { MelodeeJson.encodeToString(QueueMixDto.serializer(), it.toDto()) },
            updatedAt = now(),
        )

    private fun rows(
        key: String,
        entries: List<QueueEntry>,
        startOrdinal: Int,
    ): List<LiveQueueEntryEntity> = entries.mapIndexed { index, entry ->
        LiveQueueEntryEntity(
            accountKey = key,
            ordinal = startOrdinal + index,
            entryId = entry.entryId,
            track = MelodeeJson.encodeToString(SnapshotTrackDto.serializer(), entry.track.toSnapshot()),
        )
    }

    private fun isAppend(previous: List<QueueEntry>, current: List<QueueEntry>): Boolean =
        current.size > previous.size && current.subList(0, previous.size) == previous

    private fun org.melodee.android.data.LiveQueueLoad.decode(): PlaybackSnapshot? {
        if (entries.isEmpty()) return null
        val range = entries.indices
        val order = runCatching {
            MelodeeJson.decodeFromString(ListSerializer(Int.serializer()), state.shuffleOrder)
        }.getOrNull()?.takeIf { it.size == entries.size && it.toSet() == range.toSet() }
            ?: range.toList()
        val decodedEntries = entries.map {
            QueueEntry(
                entryId = it.entryId,
                track = MelodeeJson.decodeFromString(SnapshotTrackDto.serializer(), it.track).toDomain(),
            )
        }
        return PlaybackSnapshot(
            entries = decodedEntries,
            currentIndex = state.currentIndex.coerceIn(decodedEntries.indices),
            positionMs = state.positionMs.coerceAtLeast(0),
            shuffle = state.shuffle,
            repeatMode = state.repeatMode,
            shuffleOrder = order,
            context = runCatching { QueueContext.valueOf(state.context) }.getOrDefault(QueueContext.MANUAL),
            contextId = state.contextId,
            mix = state.mix?.let {
                runCatching { MelodeeJson.decodeFromString(QueueMixDto.serializer(), it).toDomain() }.getOrNull()
            },
            updatedAtMillis = state.updatedAt,
        )
    }

    private fun decodeLegacy(entity: QueueSnapshotEntity): PlaybackSnapshot? =
        MelodeeJson.decodeFromString(QueueSnapshotDto.serializer(), entity.payload).toDomain()
}

@Serializable
private data class QueueSnapshotDto(
    val entries: List<QueueEntryDto>,
    val currentIndex: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeatMode: Int,
    val shuffleOrder: List<Int>,
    val context: String,
    val contextId: String? = null,
    val mix: QueueMixDto? = null,
    val updatedAtMillis: Long,
) {
    fun toDomain(): PlaybackSnapshot? {
        if (entries.isEmpty()) return null
        val tracks = entries.map { QueueEntry(it.entryId, it.track.toDomain()) }
        val index = currentIndex.coerceIn(tracks.indices)
        return PlaybackSnapshot(
            entries = tracks,
            currentIndex = index,
            positionMs = positionMs.coerceAtLeast(0),
            shuffle = shuffle,
            repeatMode = repeatMode,
            shuffleOrder = shuffleOrder.takeIf { it.size == tracks.size && it.toSet() == tracks.indices.toSet() }
                ?: tracks.indices.toList(),
            context = runCatching { QueueContext.valueOf(context) }.getOrDefault(QueueContext.MANUAL),
            contextId = contextId,
            mix = mix?.toDomain(),
            updatedAtMillis = updatedAtMillis,
        )
    }
}

@Serializable
private data class QueueMixDto(
    val source: String,
    val minRating: Int,
    val seed: String? = null,
    val nextCursor: String? = null,
    val mode: String? = null,
    val exhausted: Boolean = false,
) {
    fun toDomain(): ShuffleMixState? {
        val parsedSource = runCatching { ShuffleSource.valueOf(source) }.getOrNull() ?: return null
        if (minRating !in 1..5) return null
        val parsedMode = mode?.let { runCatching { ShuffleMixMode.valueOf(it) }.getOrNull() }
            ?: if (!seed.isNullOrBlank()) ShuffleMixMode.SEEDED_CURSOR else ShuffleMixMode.NONE
        if (parsedMode == ShuffleMixMode.SEEDED_CURSOR && seed.isNullOrBlank()) return null
        return ShuffleMixState(
            source = parsedSource,
            minRating = minRating,
            mode = parsedMode,
            seed = seed,
            nextCursor = nextCursor,
            exhausted = exhausted,
        )
    }
}

@Serializable
private data class QueueEntryDto(
    val entryId: String,
    val track: SnapshotTrackDto,
)

@Serializable
private data class SnapshotTrackDto(
    val id: String,
    val title: String,
    val artist: String,
    val artistId: String = "",
    val albumId: String,
    val albumTitle: String,
    val releaseYear: Int = 0,
    val durationMs: Long,
    val trackNumber: Int,
    val discNumber: Int = 0,
    val artworkUrl: String?,
    val assetId: String = "",
    val assetDigest: String = "",
    val assetFormat: String = "",
    val editorialRevision: Long = 0,
    val favorite: Boolean = false,
    val rating: Int = 0,
) {
    fun toDomain() = Track(
        id = id,
        title = title,
        artist = artist,
        artistId = artistId,
        albumId = albumId,
        albumTitle = albumTitle,
        releaseYear = releaseYear,
        durationMs = durationMs,
        trackNumber = trackNumber,
        discNumber = discNumber,
        artwork = artworkUrl?.let(Artwork::Remote) ?: Artwork.Local(R.drawable.art_placeholder),
        assetId = assetId,
        assetDigest = assetDigest,
        assetFormat = assetFormat,
        editorialRevision = editorialRevision,
        favorite = favorite,
        rating = rating.coerceIn(0, 5),
    )
}

private fun ShuffleMixState.toDto() = QueueMixDto(
    source = source.name,
    minRating = minRating,
    seed = seed,
    nextCursor = nextCursor,
    mode = mode.name,
    exhausted = exhausted,
)

private fun Track.toSnapshot() = SnapshotTrackDto(
    id = id,
    title = title,
    artist = artist,
    artistId = artistId,
    albumId = albumId,
    albumTitle = albumTitle,
    releaseYear = releaseYear,
    durationMs = durationMs,
    trackNumber = trackNumber,
    discNumber = discNumber,
    artworkUrl = (artwork as? Artwork.Remote)?.url,
    assetId = assetId,
    assetDigest = assetDigest,
    assetFormat = assetFormat,
    editorialRevision = editorialRevision,
    favorite = favorite,
    rating = rating,
)
