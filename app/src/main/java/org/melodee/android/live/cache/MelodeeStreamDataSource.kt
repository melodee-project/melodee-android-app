package org.melodee.android.live.cache

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import org.melodee.android.ignoreFailure
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.core.auth.AccessResult
import org.melodee.core.stream.StreamRequestPolicy
import org.melodee.core.stream.StreamResponseCheck

/**
 * Strong ETag validators observed for a cached representation, used to assert that
 * resumed byte ranges still describe the same bytes.
 *
 * Validators are transport metadata, not identity: [StreamIdentity] already pins
 * the asset id and content digest, so losing this map can never splice two
 * representations. It only lets the client *detect* a server-side contradiction.
 */
@UnstableApi
class StreamValidators(private val maxEntries: Int = 512) {
    private val entries = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > maxEntries
    }

    @Synchronized fun get(cacheKey: String): String? = entries[cacheKey]

    @Synchronized fun put(cacheKey: String, validator: String) {
        entries[cacheKey] = validator
    }

    @Synchronized fun remove(cacheKey: String) {
        entries.remove(cacheKey)
    }

    @Synchronized fun clear() = entries.clear()

    @Synchronized fun size(): Int = entries.size
}

/**
 * An [HttpDataSource] that resolves the app-private `melodee://` media URI into the
 * current authenticated stream request **on every connection**.
 *
 * Why this exists rather than a captured header or a minted URL:
 * - the Melodee server streams bytes directly from
 *   `GET /api/v1/tracks/{id}/stream`; no JSON call returns a signed URL;
 * - credentials expire and rotate independently of a long-lived player, so a header
 *   captured when the player was built would become stale mid-album;
 * - `Range` must be preserved on recovery, and `If-Range` lets the server tell the
 *   client that the asset changed instead of silently returning different bytes.
 */
@UnstableApi
class MelodeeStreamDataSource(
    private val upstream: HttpDataSource,
    private val session: LiveSessionManager,
    private val api: MelodeeApi,
    private val allowInsecureLoopback: Boolean,
    private val validators: StreamValidators,
    private val resolveTimeoutMillis: Long = 20_000,
    private val onValidated: (StreamIdentity, String) -> Unit = { _, _ -> },
    private val onAssetChanged: (StreamIdentity) -> Unit = { _ -> },
    private val explicitPresence: () -> Boolean = { false },
) : HttpDataSource by upstream {

    override fun open(dataSpec: DataSpec): Long {
        val identity = StreamIdentity.parse(dataSpec.uri.toString())
            ?: throw IOException("Melodee media URI is malformed")
        val origin = OriginPolicy.normalize(identity.serverId, allowInsecureLoopback).getOrElse {
            throw IOException("The Melodee server address is not valid", it)
        }
        var bearer = try {
            runBlocking {
                withTimeout(resolveTimeoutMillis) {
                    (session.accessToken() as? AccessResult.Available)?.accessToken
                }
            }
        } catch (error: Exception) {
            throw IOException("Sign in to stream this track", error)
        } ?: throw IOException("Sign in to stream this track")

        val url: HttpUrl = api.streamUrl(origin, identity.trackId, identity.assetId.ifBlank { null })
        val cacheKey = identity.cacheKey()
        var plan = StreamRequestPolicy.plan(
            bearer = bearer,
            position = dataSpec.position,
            knownValidator = validators.get(cacheKey),
        )
        var retriedAfterUnauthorized = false

        while (true) {
            val headers = if (explicitPresence()) {
                plan.headers + (HEADER_PRESENCE_MODE to PRESENCE_EXPLICIT)
            } else {
                plan.headers
            }
            val request = dataSpec.buildUpon()
                .setUri(url.toString().toUri())
                .setHttpRequestHeaders(headers)
                .build()
            val length = try {
                upstream.open(request)
            } catch (error: HttpDataSource.InvalidResponseCodeException) {
                when {
                    error.responseCode == HTTP_RANGE_NOT_SATISFIABLE -> {
                        // The server no longer agrees that this range exists in this asset.
                        validators.remove(cacheKey)
                        onAssetChanged(identity)
                        throw AssetChangedException(
                            "The server no longer serves the requested byte range for this asset",
                            error,
                        )
                    }

                    error.responseCode == HTTP_UNAUTHORIZED && !retriedAfterUnauthorized -> {
                        // Only a 401 is a credential-recovery signal. Ask the one
                        // coordinator for a replacement, passing the rejected value so a
                        // concurrent rotation is reused rather than repeated.
                        val recovered = try {
                            runBlocking {
                                withTimeout(resolveTimeoutMillis) {
                                    session.accessToken(rejectedAccessToken = bearer)
                                }
                            }
                        } catch (recoveryError: Exception) {
                            throw IOException("Sign in to stream this track", recoveryError)
                        }
                        val available = recovered as? AccessResult.Available
                            ?: throw IOException("Sign in to stream this track", error)
                        ignoreFailure { upstream.close() }
                        bearer = available.accessToken
                        plan = StreamRequestPolicy.plan(
                            bearer = bearer,
                            position = dataSpec.position,
                            knownValidator = validators.get(cacheKey),
                        )
                        retriedAfterUnauthorized = true
                        continue
                    }

                    // 403 is a permission decision: no rotation, no replay.
                    else -> throw error
                }
            }
            val responseValidator = upstream.responseHeaders["ETag"]?.firstOrNull()
                ?: identity.validator
            when (val check = StreamRequestPolicy.check(plan.sentValidator, responseValidator)) {
                is StreamResponseCheck.AssetChanged -> {
                    validators.remove(cacheKey)
                    onAssetChanged(identity)
                    throw AssetChangedException(
                        "The server returned different bytes for a cached range; reloading",
                    )
                }
                is StreamResponseCheck.Consistent -> {
                    val validator = check.validator
                    if (validator != null) {
                        validators.put(cacheKey, validator)
                        onValidated(identity, validator)
                    }
                }
            }
            return length
        }
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() = upstream.close()

    companion object {
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_RANGE_NOT_SATISFIABLE = 416
        const val HEADER_PRESENCE_MODE = "X-Melodee-Presence"
        const val PRESENCE_EXPLICIT = "explicit"
    }
}

/** Factory wrapper so the transfer listener and default properties stay with the HTTP source. */
@UnstableApi
class MelodeeStreamDataSourceFactory(
    private val upstreamFactory: HttpDataSource.Factory,
    private val session: LiveSessionManager,
    private val api: MelodeeApi,
    private val allowInsecureLoopback: Boolean,
    private val validators: StreamValidators,
    private val resolveTimeoutMillis: Long = 20_000,
    private val onAssetChanged: (StreamIdentity) -> Unit = { _ -> },
    private val explicitPresence: () -> Boolean = { false },
) : HttpDataSource.Factory by upstreamFactory {

    override fun createDataSource(): HttpDataSource = MelodeeStreamDataSource(
        upstream = upstreamFactory.createDataSource(),
        session = session,
        api = api,
        allowInsecureLoopback = allowInsecureLoopback,
        validators = validators,
        resolveTimeoutMillis = resolveTimeoutMillis,
        onAssetChanged = onAssetChanged,
        explicitPresence = explicitPresence,
    )
}

/** Exposed for tests that need to reason about the same timeouts the player uses. */
internal val STREAM_TIMEOUTS: Long = TimeUnit.SECONDS.toMillis(20)
