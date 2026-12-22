package org.melodee.android.live.cache

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import java.io.File
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.auth.LiveSessionManager

/**
 * One bounded, app-private audio cache shared by playback and prefetch.
 *
 * - Cache keys are stable stream identities (server/account/track/asset/digest/
 *   representation), never tokens or transport URLs.
 * - A cache hit is served before any credential resolution, so a fully cached track
 *   keeps playing through a renewal or a dead zone.
 * - A miss resolves the current credential on the connection that is being opened;
 *   no header is captured for the lifetime of the player.
 */
@UnstableApi
class AudioCache(
    context: Context,
    private val session: LiveSessionManager,
    private val api: MelodeeApi,
    private val allowInsecureLoopback: Boolean,
    supportsExplicitPresence: () -> Boolean = { false },
    maxBytes: Long = DEFAULT_MAX_BYTES,
    private val validators: StreamValidators = StreamValidators(),
) {
    private val cache: Cache = SimpleCache(
        File(context.cacheDir, CACHE_DIRECTORY),
        LeastRecentlyUsedCacheEvictor(maxBytes),
        StandaloneDatabaseProvider(context),
    )

    private val httpFactory = DefaultHttpDataSource.Factory()
        .setUserAgent("Melodee-Android/${context.packageManager.getPackageInfo(context.packageName, 0).versionName}")
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(30_000)
        .setAllowCrossProtocolRedirects(false)
        .setDefaultRequestProperties(mapOf("Accept" to "*/*"))

    private val streamFactory = MelodeeStreamDataSourceFactory(
        upstreamFactory = httpFactory,
        session = session,
        api = api,
        allowInsecureLoopback = allowInsecureLoopback,
        validators = validators,
        onAssetChanged = { identity -> cache.removeResource(identity.cacheKey()) },
        explicitPresence = supportsExplicitPresence,
    )

    private val cacheKeyFactory = CacheKeyFactory { dataSpec ->
        StreamIdentity.parse(dataSpec.uri.toString())?.cacheKey() ?: "unscoped-${dataSpec.uri}"
    }

    private val cacheDataSourceFactory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(streamFactory)
        .setCacheKeyFactory(cacheKeyFactory)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    val dataSourceFactory: DataSource.Factory = cacheDataSourceFactory

    fun createPrefetchDataSource(): CacheDataSource = cacheDataSourceFactory.createDataSource()

    val mediaSourceFactory: MediaSource.Factory = DefaultMediaSourceFactory(dataSourceFactory)

    fun contentLength(cacheKey: String): Long =
        androidx.media3.datasource.cache.ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))

    fun cachedBytes(cacheKey: String): Long {
        val length = contentLength(cacheKey).takeIf { it > 0 } ?: Long.MAX_VALUE
        return cache.getCachedBytes(cacheKey, 0, length).coerceAtLeast(0)
    }

    fun isCached(cacheKey: String, position: Long, length: Long): Boolean =
        cache.isCached(cacheKey, position, length)

    /** Drop every cached representation for one identity, e.g. after a validator change. */
    fun invalidate(identity: StreamIdentity) {
        cache.removeResource(identity.cacheKey())
        validators.remove(identity.cacheKey())
    }

    /** Logout/account switch removes account audio; untracked URIs are not account data. */
    fun clearAccountAudio() {
        cache.keys.filter { it.startsWith(CACHE_KEY_PREFIX) }.forEach(cache::removeResource)
        validators.clear()
    }

    fun isMediaUri(uri: Uri): Boolean = StreamIdentity.isMediaUri(uri.toString())

    companion object {
        const val DEFAULT_MAX_BYTES = 1_024L * 1_024L * 1_024L
        const val CACHE_KEY_PREFIX = "audio-v1-"
        private const val CACHE_DIRECTORY = "audio-cache"
    }
}
