package org.melodee.android.live.cache

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import org.melodee.core.cache.TrackKey

/**
 * Stable identity of one streamable byte sequence.
 *
 * The Melodee server selects a Track's preferred immutable asset and identifies it
 * by `preferredAsset.id` plus a content digest (`"sha256:<digest>"` ETag). Both are
 * part of the identity because a preferred-asset change or a different
 * representation must never reuse or splice another's cached bytes. When a list
 * response has not resolved the asset, [assetId] is blank and the transport asks
 * for the server's current preferred asset; resumed ranges remain guarded by the
 * digest validator.
 *
 * The identity contains no token, transport URL or signed parameter, so it is safe
 * to persist in a queue snapshot and to use as a cache key. The server and account
 * are part of both the media URI and the cache key so one account's audio can never
 * be served to another.
 *
 * Pure JVM: no Android types, so the identity and its encoding are unit testable.
 */
data class StreamIdentity(
    val serverId: String,
    val accountId: String,
    val trackId: String,
    val assetId: String,
    val assetDigest: String,
    val format: String,
) {
    init {
        require(serverId.isNotBlank() && accountId.isNotBlank() && trackId.isNotBlank())
        // A blank asset id means "the server's current preferred asset". It is a
        // legitimate identity: the server selects the published representation and
        // the ETag/disgest validator still protects resumed ranges.
    }

    val representation: String get() = if (format.isBlank()) "original" else format

    /** Strong validator the server publishes for these bytes, or `null` when unknown. */
    val validator: String? get() = assetDigest.takeIf { it.isNotBlank() }?.let { "\"sha256:$it\"" }

    fun cacheKey(): String = TrackKey(
        serverId = serverId,
        accountId = accountId,
        trackId = trackId,
        revision = "$assetId|$assetDigest",
        rendition = representation,
    ).cacheKey()

    /** Stable in-app media URI. Contains no secret and is safe to persist in a queue. */
    fun mediaUri(): String = buildString {
        append(SCHEME).append("://").append(HOST).append('/').append(encode(trackId))
        append('?').append("sid=").append(encode(serverId))
        append('&').append("aid=").append(encode(accountId))
        if (assetId.isNotBlank()) append('&').append("asset=").append(encode(assetId))
        if (assetDigest.isNotBlank()) append('&').append("digest=").append(encode(assetDigest))
        if (format.isNotBlank()) append('&').append("format=").append(encode(format))
    }

    companion object {
        const val SCHEME = "melodee"
        const val HOST = "track"

        fun parse(uri: String): StreamIdentity? {
            val parsed = runCatching { URI(uri) }.getOrNull() ?: return null
            if (!parsed.scheme.equals(SCHEME, ignoreCase = true)) return null
            if (!parsed.host.equals(HOST, ignoreCase = true)) return null
            // getPath() is already percent-decoded; the track id is stored verbatim.
            val trackId = parsed.path?.trimStart('/')?.takeIf { it.isNotBlank() } ?: return null
            val query = parseQuery(parsed.rawQuery)
            val serverId = query["sid"]?.takeIf { it.isNotBlank() } ?: return null
            val accountId = query["aid"]?.takeIf { it.isNotBlank() } ?: return null
            val assetId = query["asset"].orEmpty()
            return StreamIdentity(
                serverId = serverId,
                accountId = accountId,
                trackId = trackId,
                assetId = assetId,
                assetDigest = query["digest"].orEmpty(),
                format = query["format"].orEmpty(),
            )
        }

        fun isMediaUri(uri: String): Boolean =
            runCatching { URI(uri) }.getOrNull()?.let {
                it.scheme.equals(SCHEME, ignoreCase = true) && it.host.equals(HOST, ignoreCase = true)
            } == true

        private fun parseQuery(raw: String?): Map<String, String> {
            if (raw.isNullOrBlank()) return emptyMap()
            return raw.split('&').mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) null else decode(pair.substring(0, index)) to decode(pair.substring(index + 1))
            }.toMap()
        }

        private fun encode(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun decode(value: String): String =
            runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }
}

/** Raised when the server reports different bytes than the cached representation. */
class AssetChangedException(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)
