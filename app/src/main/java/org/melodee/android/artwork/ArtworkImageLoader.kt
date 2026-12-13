package org.melodee.android.artwork

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.Path.Companion.toOkioPath
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.core.auth.AccessResult

/**
 * Artwork pipeline bounds. Artwork is capped independently of audio so a browsing
 * session can never evict the audio buffer that is keeping playback alive.
 */
object ArtworkCachePolicy {
    const val DISK_CACHE_BYTES: Long = 256L * 1024 * 1024
    const val MEMORY_FRACTION: Double = 0.15
    const val DISK_DIRECTORY = "artwork-cache"
    const val CONNECT_TIMEOUT_SECONDS = 10L
    const val READ_TIMEOUT_SECONDS = 20L
    const val CALL_TIMEOUT_SECONDS = 30L
}

/**
 * Adds the current credential to same-origin artwork requests only.
 *
 * Catalog artwork is public, but a private playlist's artwork is authorised by the
 * owning account, so the same credential authority must be available to the image
 * pipeline. A foreign host never receives the header, and a request that cannot
 * resolve a credential is sent anonymously rather than blocked.
 */
@OptIn(UnstableApi::class)
class ArtworkAuthInterceptor(
    private val session: LiveSessionManager,
    private val allowInsecureLoopback: Boolean,
    private val credentialTimeoutMillis: Long = 5_000,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.isArtworkRequest()) return chain.proceed(request)
        val token = runBlocking {
            runCatching {
                withTimeout(credentialTimeoutMillis) {
                    (session.accessToken() as? AccessResult.Available)?.accessToken
                }
            }.getOrNull()
        } ?: return chain.proceed(request)
        val origin = runBlocking { session.currentAccount() }?.let {
            OriginPolicy.normalize(it.serverId, allowInsecureLoopback).getOrNull()
        } ?: return chain.proceed(request)
        if (!OriginPolicy.isSameOrigin(origin, request.url)) return chain.proceed(request)
        return chain.proceed(
            request.newBuilder()
                .header("Authorization", "Bearer $token")
                .build(),
        )
    }

    private fun HttpUrl.isArtworkRequest(): Boolean =
        encodedPath.startsWith("/api/v1/artworks/") ||
            encodedPath == "/api/v1/profile/avatar"
}

/**
 * One process-wide Coil loader with a bounded memory cache and a bounded disk cache.
 *
 * The server's artwork routes carry strong `ETag`s and `Cache-Control`
 * (`public, max-age=300` for the owner route, `public, max-age=31536000, immutable`
 * for a pinned variant, `private, no-store` for private playlist artwork). Coil 3's
 * default `CacheStrategy` honours those headers, so fresh artwork is served from
 * disk without a request and stale artwork is revalidated with `If-None-Match`
 * before its bytes are reused.
 */
@OptIn(UnstableApi::class)
fun buildArtworkImageLoader(
    context: Context,
    session: LiveSessionManager,
    allowInsecureLoopback: Boolean,
): ImageLoader {
    val client = OkHttpClient.Builder()
        .connectTimeout(ArtworkCachePolicy.CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(ArtworkCachePolicy.READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(ArtworkCachePolicy.CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .addInterceptor(ArtworkAuthInterceptor(session, allowInsecureLoopback))
        .build()
    val directory = context.cacheDir.resolve(ArtworkCachePolicy.DISK_DIRECTORY).toOkioPath()
    return ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context, ArtworkCachePolicy.MEMORY_FRACTION)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(directory)
                .maxSizeBytes(ArtworkCachePolicy.DISK_CACHE_BYTES)
                .build()
        }
        .crossfade(120)
        .build()
}
