package org.melodee.android.live.api

import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Strict-but-tolerant JSON policy for the native API.
 *
 * Unknown fields are ignored so an additive server release cannot break an
 * already-installed client; nulls are omitted on encode; nulls for non-nullable
 * fields fall back to their declared default.
 */
val MelodeeJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    coerceInputValues = true
}

/** A validated HTTPS server origin. [id] contains no path, query or credentials. */
data class ServerOrigin(val baseUrl: HttpUrl, val id: String) {
    /** Absolute URL for a relative API path such as `api/v1/tracks`. */
    fun api(path: String): HttpUrl = baseUrl.newBuilder().addPathSegments(path).build()

    override fun toString(): String = id
}

object OriginPolicy {
    /**
     * Requires HTTPS. Cleartext loopback is permitted only for debug builds so
     * emulator/MockWebServer integration tests can exercise the real transport.
     * Never accept credentials, query strings or fragments as part of an origin.
     */
    fun normalize(input: String, allowInsecureLoopback: Boolean): Result<ServerOrigin> {
        val raw = input.trim()
        if (raw.isEmpty()) return Result.failure(IllegalArgumentException("Enter a server address"))
        val url = raw.toHttpUrlOrNull()
            ?: return Result.failure(IllegalArgumentException("Enter a valid HTTPS server address"))
        if (url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null
        ) {
            return Result.failure(
                IllegalArgumentException(
                    "Enter only the server origin, without credentials, query or fragment",
                ),
            )
        }
        if (url.encodedPath.isNotEmpty() && url.encodedPath != "/") {
            return Result.failure(
                IllegalArgumentException("Enter only the server address; the app adds the Melodee API path"),
            )
        }
        val loopback = url.host == "127.0.0.1" || url.host == "localhost" || url.host == "::1"
        if (url.scheme != "https" && !(allowInsecureLoopback && loopback && url.scheme == "http")) {
            return Result.failure(IllegalArgumentException("Melodee requires an HTTPS server address"))
        }
        val origin = url.newBuilder()
            .encodedPath("/")
            .query(null)
            .fragment(null)
            .build()
        val id = buildString {
            append(origin.scheme).append("://").append(origin.host)
            if (origin.port != HttpUrl.defaultPort(origin.scheme)) append(':').append(origin.port)
        }
        return Result.success(ServerOrigin(origin, id))
    }

    fun isSameOrigin(origin: ServerOrigin, url: HttpUrl): Boolean =
        url.scheme == origin.baseUrl.scheme &&
            url.host == origin.baseUrl.host &&
            url.port == origin.baseUrl.port

    /** Resolve an API or artwork URL only when it remains on the configured origin. */
    fun resolveSameOrigin(origin: ServerOrigin, value: String): HttpUrl? {
        val url = if (value.startsWith("http://") || value.startsWith("https://")) {
            value.toHttpUrlOrNull()
        } else {
            origin.baseUrl.resolve(value.trimStart('/'))
        } ?: return null
        return url.takeIf { isSameOrigin(origin, it) }
    }

    /** Absolute, same-origin artwork URL, or `null` when the value is unsafe. */
    fun absoluteSameOrigin(origin: ServerOrigin, value: String): String? {
        if (value.isBlank()) return null
        return resolveSameOrigin(origin, value)?.toString()
    }
}

/**
 * The server rejected the credential.
 *
 * Only `401` carries this meaning. The client may rotate a rotating session
 * credential once and replay the safe request; it must never treat this as a
 * permission error.
 */
open class ApiException(
    val statusCode: Int,
    val code: String,
    override val message: String,
) : Exception(message)

class UnauthorizedApiException(
    statusCode: Int,
    code: String,
    message: String,
) : ApiException(statusCode, code, message)

/**
 * The credential is valid but not allowed to perform this action.
 *
 * Deliberately a different type from [UnauthorizedApiException]: a `403` must not
 * rotate credentials, replay the request or sign the account out.
 */
class ForbiddenApiException(
    statusCode: Int,
    code: String,
    message: String,
) : ApiException(statusCode, code, message)

class ApiProtocolException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** `404`/`409`/`410` for a track or asset that is no longer streamable. */
fun ApiException.isMissingMedia(): Boolean =
    statusCode == 404 || statusCode == 409 || statusCode == 410
