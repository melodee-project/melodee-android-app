package org.melodee.android.catalog

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.melodee.android.R
import org.melodee.android.live.cache.StreamIdentity
import org.melodee.android.model.Artwork
import org.melodee.android.model.QueueContext
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.model.Track

/**
 * Stable media/queue metadata for live tracks.
 *
 * The MediaItem URI is an app-private `melodee://` identity, never a transport URL
 * and never a credential. The transport URL is resolved on each connection by
 * `MelodeeStreamDataSource`.
 */
object LiveMediaItems {
    const val MEDIA_ID_PREFIX = "live:track:"
    private const val KEY_ALBUM_ID = "melodee.albumId"
    private const val KEY_ALBUM_TITLE = "melodee.albumTitle"
    private const val KEY_RELEASE_YEAR = "melodee.releaseYear"
    private const val KEY_ARTIST_ID = "melodee.artistId"
    private const val KEY_DURATION = "melodee.durationMs"
    private const val KEY_TRACK_NUMBER = "melodee.trackNumber"
    private const val KEY_DISC_NUMBER = "melodee.discNumber"
    private const val KEY_ASSET_ID = "melodee.assetId"
    private const val KEY_ASSET_DIGEST = "melodee.assetDigest"
    private const val KEY_ASSET_FORMAT = "melodee.assetFormat"
    private const val KEY_REVISION = "melodee.revision"
    private const val KEY_FAVORITE = "melodee.favorite"
    private const val KEY_RATING = "melodee.rating"
    private const val KEY_DISLIKED = "melodee.disliked"
    private const val KEY_PINNED = "melodee.pinned"
    private const val KEY_QUEUE_CONTEXT = "melodee.queueContext"
    private const val KEY_QUEUE_CONTEXT_ID = "melodee.queueContextId"
    private const val KEY_MIX_SOURCE = "melodee.shuffleMix.source"
    private const val KEY_MIX_MIN_RATING = "melodee.shuffleMix.minRating"
    private const val KEY_MIX_SEED = "melodee.shuffleMix.seed"
    private const val KEY_MIX_NEXT_CURSOR = "melodee.shuffleMix.nextCursor"
    private const val KEY_MIX_MODE = "melodee.shuffleMix.mode"
    private const val KEY_MIX_EXHAUSTED = "melodee.shuffleMix.exhausted"

    fun mediaItem(track: Track, identity: StreamIdentity): MediaItem = MediaItem.Builder()
        .setMediaId(MEDIA_ID_PREFIX + track.id)
        .setUri(identity.mediaUri())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist.takeIf { it.isNotBlank() })
                .setAlbumTitle(track.albumTitle.takeIf { it.isNotBlank() })
                .setArtworkUri((track.artwork as? Artwork.Remote)?.url?.let(Uri::parse))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(Bundle().apply {
                    putString(KEY_ALBUM_ID, track.albumId)
                    putString(KEY_ALBUM_TITLE, track.albumTitle)
                    putLong(KEY_RELEASE_YEAR, track.releaseYear.toLong())
                    putString(KEY_ARTIST_ID, track.artistId)
                    putLong(KEY_DURATION, track.durationMs)
                    putInt(KEY_TRACK_NUMBER, track.trackNumber)
                    putInt(KEY_DISC_NUMBER, track.discNumber)
                    putString(KEY_ASSET_ID, track.assetId)
                    putString(KEY_ASSET_DIGEST, track.assetDigest)
                    putString(KEY_ASSET_FORMAT, track.assetFormat)
                    putLong(KEY_REVISION, track.editorialRevision)
                    putBoolean(KEY_FAVORITE, track.favorite)
                    putInt(KEY_RATING, track.rating)
                    putBoolean(KEY_DISLIKED, track.disliked)
                    putBoolean(KEY_PINNED, track.pinned)
                })
                .build(),
        )
        .build()

    /**
     * Carries the phone's playback context across `MediaController` IPC.
     *
     * `MediaMetadata.extras` is part of the stable Media3 metadata contract and, unlike
     * `RequestMetadata.extras`, survives controller-to-session transport. The context is
     * queue-scoped metadata, so every item in one `setMediaItems` call carries the same
     * value and the session can read it after resolving the items.
     */
    fun withQueueContext(item: MediaItem, context: QueueContext, contextId: String?): MediaItem {
        val extras = Bundle(item.mediaMetadata.extras ?: Bundle()).apply {
            putString(KEY_QUEUE_CONTEXT, context.name)
            if (contextId.isNullOrBlank()) {
                remove(KEY_QUEUE_CONTEXT_ID)
            } else {
                putString(KEY_QUEUE_CONTEXT_ID, contextId)
            }
        }
        return item.buildUpon()
            .setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build())
            .build()
    }

    fun queueContext(item: MediaItem): QueueContext? =
        item.mediaMetadata.extras?.getString(KEY_QUEUE_CONTEXT)?.let { name ->
            runCatching { QueueContext.valueOf(name) }.getOrNull()
        }

    fun queueContextId(item: MediaItem): String? =
        item.mediaMetadata.extras?.getString(KEY_QUEUE_CONTEXT_ID)?.takeIf { it.isNotBlank() }

    /** Carries a paged Shuffle Mix continuation with the initial queue through IPC. */
    fun withShuffleMix(item: MediaItem, mix: ShuffleMixState): MediaItem {
        val extras = Bundle(item.mediaMetadata.extras ?: Bundle()).apply {
            putString(KEY_MIX_SOURCE, mix.source.name)
            putInt(KEY_MIX_MIN_RATING, mix.minRating)
            putString(KEY_MIX_SEED, mix.seed)
            putString(KEY_MIX_MODE, mix.mode.name)
            putBoolean(KEY_MIX_EXHAUSTED, mix.exhausted)
            if (mix.nextCursor.isNullOrBlank()) {
                remove(KEY_MIX_NEXT_CURSOR)
            } else {
                putString(KEY_MIX_NEXT_CURSOR, mix.nextCursor)
            }
        }
        return item.buildUpon()
            .setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build())
            .build()
    }

    fun shuffleMixState(item: MediaItem): ShuffleMixState? {
        val extras = item.mediaMetadata.extras ?: return null
        val source = extras.getString(KEY_MIX_SOURCE)?.let {
            runCatching { ShuffleSource.valueOf(it) }.getOrNull()
        } ?: return null
        val seed = extras.getString(KEY_MIX_SEED)?.takeIf { it.isNotBlank() }
        val minRating = extras.getInt(KEY_MIX_MIN_RATING, 0).takeIf { it in 1..5 } ?: return null
        val mode = extras.getString(KEY_MIX_MODE)?.let {
            runCatching { ShuffleMixMode.valueOf(it) }.getOrNull()
        } ?: if (seed != null) ShuffleMixMode.SEEDED_CURSOR else return null
        return ShuffleMixState(
            source = source,
            minRating = minRating,
            mode = mode,
            seed = seed,
            nextCursor = extras.getString(KEY_MIX_NEXT_CURSOR)?.takeIf { it.isNotBlank() },
            exhausted = extras.getBoolean(KEY_MIX_EXHAUSTED, false),
        )
    }

    /** Re-applies a source item's queue context when resolution rebuilds its metadata. */
    fun carryQueueContext(from: MediaItem, to: MediaItem): MediaItem {
        var result = to
        queueContext(from)?.let { result = withQueueContext(result, it, queueContextId(from)) }
        shuffleMixState(from)?.let { result = withShuffleMix(result, it) }
        return result
    }

    /** Rebuild metadata from a controller-owned item without any network access. */
    fun trackFrom(item: MediaItem): Track? {
        val mediaId = item.mediaId
        if (!mediaId.startsWith(MEDIA_ID_PREFIX)) return null
        val metadata = item.mediaMetadata
        val extras = metadata.extras
        return Track(
            id = mediaId.removePrefix(MEDIA_ID_PREFIX),
            title = metadata.title?.toString().orEmpty().ifBlank { "Unknown song" },
            artist = metadata.artist?.toString().orEmpty(),
            artistId = extras?.getString(KEY_ARTIST_ID).orEmpty(),
            albumId = extras?.getString(KEY_ALBUM_ID).orEmpty(),
            albumTitle = metadata.albumTitle?.toString().orEmpty()
                .ifEmpty { extras?.getString(KEY_ALBUM_TITLE).orEmpty() },
            releaseYear = (extras?.getLong(KEY_RELEASE_YEAR, 0L) ?: 0L).toInt(),
            durationMs = extras?.getLong(KEY_DURATION, 0L) ?: 0L,
            trackNumber = extras?.getInt(KEY_TRACK_NUMBER, 0) ?: 0,
            discNumber = extras?.getInt(KEY_DISC_NUMBER, 0) ?: 0,
            artwork = metadata.artworkUri?.let { Artwork.Remote(it.toString()) }
                ?: Artwork.Local(R.drawable.art_placeholder),
            assetId = extras?.getString(KEY_ASSET_ID).orEmpty(),
            assetDigest = extras?.getString(KEY_ASSET_DIGEST).orEmpty(),
            assetFormat = extras?.getString(KEY_ASSET_FORMAT).orEmpty(),
            editorialRevision = extras?.getLong(KEY_REVISION, 0L) ?: 0L,
            favorite = extras?.getBoolean(KEY_FAVORITE, false) ?: false,
            rating = (extras?.getInt(KEY_RATING, 0) ?: 0).coerceIn(0, 5),
            disliked = extras?.getBoolean(KEY_DISLIKED, false) ?: false,
            pinned = extras?.getBoolean(KEY_PINNED, false) ?: false,
        )
    }
}
