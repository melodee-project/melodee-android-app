package org.melodee.android.live.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import org.melodee.android.R
import org.melodee.android.data.QueueSnapshotDao
import org.melodee.android.data.QueueSnapshotEntity
import org.melodee.android.live.api.MelodeeJson
import org.melodee.android.model.Artwork
import org.melodee.android.model.PlaybackSnapshot
import org.melodee.android.model.QueueContext
import org.melodee.android.model.QueueEntry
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
 */
class LiveQueueStore(
    private val dao: QueueSnapshotDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun save(account: AccountScope, snapshot: PlaybackSnapshot) {
        val payload = MelodeeJson.encodeToString(snapshot.toDto(now()))
        dao.save(QueueSnapshotEntity(accountKey(account), payload, now()))
    }

    suspend fun load(account: AccountScope): PlaybackSnapshot? {
        val entity = dao.load(accountKey(account)) ?: return null
        return runCatching {
            val dto = MelodeeJson.decodeFromString(QueueSnapshotDto.serializer(), entity.payload)
            dto.toDomain()
        }.getOrNull()
    }

    suspend fun clear(account: AccountScope) = dao.delete(accountKey(account))

    suspend fun clearAll() = dao.clear()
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
    val seed: String,
    val nextCursor: String? = null,
) {
    fun toDomain(): ShuffleMixState? {
        val parsedSource = runCatching { ShuffleSource.valueOf(source) }.getOrNull() ?: return null
        if (minRating !in 1..5 || seed.isBlank()) return null
        return ShuffleMixState(parsedSource, minRating, seed, nextCursor)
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

private fun PlaybackSnapshot.toDto(timestamp: Long) = QueueSnapshotDto(
    entries = entries.map { entry ->
        QueueEntryDto(
            entryId = entry.entryId,
            track = entry.track.toSnapshot(),
        )
    },
    currentIndex = currentIndex,
    positionMs = positionMs,
    shuffle = shuffle,
    repeatMode = repeatMode,
    shuffleOrder = shuffleOrder,
    context = context.name,
    contextId = contextId,
    mix = mix?.let { QueueMixDto(it.source.name, it.minRating, it.seed, it.nextCursor) },
    updatedAtMillis = timestamp,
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
