package org.melodee.android.live.prefetch

import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheWriter
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import org.melodee.android.ignoreFailure
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.android.live.cache.AudioCache
import org.melodee.android.live.catalog.streamIdentity
import org.melodee.android.model.Track
import org.melodee.core.auth.AccountScope
import org.melodee.core.cache.CachedTrack

/**
 * A download is over budget when the declared length is known and too large, or
 * when a chunked/unknown-length stream has already written past the limit.
 */
internal fun exceedsDownloadBudget(requestLength: Long, bytesCached: Long, maxBytes: Long): Boolean =
    (requestLength > 0 && requestLength > maxBytes) || bytesCached > maxBytes

/**
 * CacheWriter implementation over the same cache and authenticated data source as
 * playback, so a prefetched track is later a playback cache hit and two downloads of
 * the same bytes are deduplicated by the shared cache key.
 */
@UnstableApi
class Media3TrackDownloader(
    private val audioCache: AudioCache,
    private val session: LiveSessionManager,
    private val allowInsecureLoopback: Boolean,
) : TrackDownloader {
    override suspend fun cached(track: Track): CachedTrack? {
        val identity = identityFor(track) ?: return null
        val key = identity.cacheKey()
        val bytes = audioCache.cachedBytes(key)
        if (bytes <= 0) return null
        val length = audioCache.contentLength(key)
        return CachedTrack(bytes, length > 0 && audioCache.isCached(key, 0, length))
    }

    override suspend fun download(track: Track, maxBytes: Long, onBytes: (Long) -> Unit): Long {
        val identity = identityFor(track) ?: return 0
        val key = identity.cacheKey()
        if (audioCache.isCached(key, 0, audioCache.contentLength(key).coerceAtLeast(0)) &&
            audioCache.contentLength(key) > 0
        ) {
            // Another caller (playback or a previous plan) already fetched it.
            return audioCache.cachedBytes(key)
        }
        val dataSource = audioCache.createPrefetchDataSource()
        val dataSpec = DataSpec.Builder()
            .setUri(identity.mediaUri().toUri())
            .setKey(key)
            .build()
        val job = currentCoroutineContext()[Job]
        var writer: CacheWriter? = null
        var cancelledForBudget = false
        val progress = CacheWriter.ProgressListener { requestLength, bytesCached, newBytesCached ->
            if (job?.isActive != true) {
                writer?.cancel()
            } else if (exceedsDownloadBudget(requestLength, bytesCached, maxBytes)) {
                cancelledForBudget = true
                writer?.cancel()
            } else {
                onBytes(newBytesCached)
            }
        }
        val activeWriter = CacheWriter(dataSource, dataSpec, ByteArray(BUFFER_BYTES), progress)
        writer = activeWriter
        val closed = AtomicBoolean(false)
        fun closeOnce() {
            if (closed.compareAndSet(false, true)) ignoreFailure { dataSource.close() }
        }
        try {
            executeCancellableDownload(
                cache = { activeWriter.cache() },
                cancel = { activeWriter.cancel() },
                close = ::closeOnce,
            )
        } finally {
            closeOnce()
        }
        return if (cancelledForBudget) 0 else audioCache.cachedBytes(key)
    }

    private suspend fun identityFor(track: Track): org.melodee.android.live.cache.StreamIdentity? {
        val account = session.currentAccount() ?: return null
        val origin = OriginPolicy.normalize(account.serverId, allowInsecureLoopback).getOrElse {
            // An unusable server id simply means "do not prefetch".
            return null
        }
        return streamIdentity(
            track,
            AccountScope(account.serverId, account.accountId),
            origin.id,
        )
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
    }
}
