package org.melodee.android.live.api

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.melodee.core.auth.DevicePollOutcome

/** Result of one rotating session exchange, including whether bytes may have reached the server. */
sealed interface SessionRefreshResult {
    data class Success(
        val accessToken: String,
        val rotateAtMillis: Long,
        val sessionExpiresAtMillis: Long,
        val accountId: String?,
    ) : SessionRefreshResult

    data class Failure(
        val statusCode: Int,
        val code: String,
        val message: String,
        val requestWritten: Boolean,
    ) : SessionRefreshResult

    data class Network(val error: IOException, val requestWritten: Boolean) : SessionRefreshResult
}

/**
 * Typed OkHttp client for the audited native Melodee API v1.
 *
 * Contract rules encoded here:
 * - no redirect is followed (`followRedirects = false`, `followSslRedirects = false`);
 * - no `Origin` or `Sec-Fetch-*` header is ever sent, because the server selects the
 *   cookie/browser credential shape from those headers and an app must receive the
 *   native bearer shape;
 * - `Authorization: Bearer <opaque credential>` is attached only to same-origin API
 *   requests, never to artwork or media transport URLs;
 * - errors are classified by HTTP status, and only `401` is a credential-recovery
 *   signal. `403` is a permission decision.
 */
class MelodeeApi(
    private val client: OkHttpClient,
    private val json: kotlinx.serialization.json.Json = MelodeeJson,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    // -- Authentication -----------------------------------------------------

    /** Public pre-login discovery. Never an authenticated startup probe. */
    suspend fun authCapabilities(origin: ServerOrigin): AuthCapabilitiesDto =
        jsonResponse(
            Request.Builder()
                .url(origin.api("api/v1/auth/capabilities"))
                .get()
                .header("Accept", "application/json")
                .build(),
            AuthCapabilitiesDto.serializer(),
        )

    suspend fun requestDeviceCode(
        origin: ServerOrigin,
        clientId: String,
        scopes: List<String>,
    ): DeviceCodeDto {
        val body = json.encodeToString(DeviceCodeRequestDto(clientId, scopes))
        return jsonResponse(
            Request.Builder()
                .url(origin.api("api/v1/auth/device/code"))
                .post(body.toRequestBody(jsonMediaType))
                .header("Accept", "application/json")
                .build(),
            DeviceCodeDto.serializer(),
        )
    }

    /**
     * One device-token poll.
     *
     * The server answers pending/slow-down/denial/expiry with HTTP 400 and an
     * OAuth machine code, so the body decides the outcome rather than the status.
     */
    suspend fun pollDeviceToken(
        origin: ServerOrigin,
        clientId: String,
        deviceCode: String,
    ): DevicePollOutcome = withContext(Dispatchers.IO) {
        val body = json.encodeToString(DeviceTokenRequestDto(clientId, deviceCode))
        val request = Request.Builder()
            .url(origin.api("api/v1/auth/device/token"))
            .post(body.toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .build()
        val response = try {
            client.newCall(request).await()
        } catch (error: IOException) {
            return@withContext DevicePollOutcome.Failed("network", "Could not reach the Melodee server")
        }
        response.use {
            val text = it.body.string()
            if (it.isSuccessful) {
                val token = try {
                    json.decodeFromString(DeviceTokenDto.serializer(), text)
                } catch (_: SerializationException) {
                    return@withContext DevicePollOutcome.Failed(
                        "invalid_response",
                        "The server returned an unreadable credential",
                    )
                }
                if (token.accessToken.isBlank() || token.expiresIn <= 0) {
                    return@withContext DevicePollOutcome.Failed(
                        "invalid_response",
                        "The server returned an incomplete credential",
                    )
                }
                return@withContext DevicePollOutcome.Approved(
                    accessToken = token.accessToken,
                    expiresInSeconds = token.expiresIn,
                    scopes = token.scopes,
                )
            }
            when (val code = errorCode(text)) {
                "authorization_pending" -> DevicePollOutcome.Pending
                "slow_down" -> DevicePollOutcome.SlowDown
                "access_denied" -> DevicePollOutcome.Denied
                "expired_token" -> DevicePollOutcome.Expired
                "invalid_client" -> DevicePollOutcome.Failed(
                    "invalid_client",
                    "This server does not authorise the Melodee Android client",
                )
                "device_unavailable" -> DevicePollOutcome.Failed(
                    "device_unavailable",
                    "The account is not available for device authorisation",
                )
                else -> DevicePollOutcome.Failed(
                    code.ifBlank { "http_${it.code}" },
                    errorMessage(text),
                )
            }
        }
    }

    /**
     * `POST /api/v1/auth/refresh` for a rotating session credential.
     *
     * Only [org.melodee.core.auth.CredentialKind.SESSION] may call this. The same
     * opaque value is both bearer and refresh material; the server returns the
     * replacement, its rotation deadline and the absolute family expiry.
     */
    suspend fun refreshSession(origin: ServerOrigin, refreshToken: String): SessionRefreshResult {
        val tracking = WriteTrackingListener()
        val scoped = client.newBuilder().eventListener(tracking).build()
        val body = json.encodeToString(RefreshRequestDto(refreshToken))
        val request = Request.Builder()
            .url(origin.api("api/v1/auth/refresh"))
            .post(body.toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .build()
        return withContext(Dispatchers.IO) {
            val response = try {
                scoped.newCall(request).await()
            } catch (error: IOException) {
                return@withContext SessionRefreshResult.Network(error, tracking.requestWritten)
            }
            response.use {
                val text = it.body.string()
                if (it.isSuccessful) {
                    val dto = try {
                        json.decodeFromString(SessionRefreshDto.serializer(), text)
                    } catch (_: SerializationException) {
                        return@withContext SessionRefreshResult.Network(
                            IOException("Invalid refresh response"),
                            true,
                        )
                    }
                    return@withContext SessionRefreshResult.Success(
                        accessToken = dto.accessToken.ifBlank { dto.token.orEmpty() },
                        rotateAtMillis = dto.rotateAtMillis,
                        sessionExpiresAtMillis = dto.sessionExpiresAtMillis,
                        accountId = dto.accountId,
                    )
                }
                SessionRefreshResult.Failure(
                    statusCode = it.code,
                    code = errorCode(text),
                    message = errorMessage(text),
                    requestWritten = tracking.requestWritten,
                )
            }
        }
    }

    /**
     * Ends the credential used by this install.
     *
     * An automation credential is revoked through
     * `DELETE /api/v1/auth/automation-tokens/self` (`/auth/logout` rejects device
     * credentials with 403). An interactive session uses `/auth/logout`.
     */
    suspend fun revokeAutomationCredential(origin: ServerOrigin, accessToken: String) {
        executeNoContent(
            Request.Builder()
                .url(origin.api("api/v1/auth/automation-tokens/self"))
                .delete()
                .header("Accept", "application/json")
                .header("Authorization", "Bearer $accessToken")
                .build(),
        )
    }

    suspend fun logoutSession(origin: ServerOrigin, accessToken: String) {
        executeNoContent(
            Request.Builder()
                .url(origin.api("api/v1/auth/logout"))
                .post(ByteArray(0).toRequestBody(null))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer $accessToken")
                .build(),
        )
    }

    suspend fun principal(origin: ServerOrigin, accessToken: String): PrincipalDto =
        jsonResponse(authorizedGet(origin, accessToken, "api/v1/auth/principal"), PrincipalDto.serializer())

    suspend fun capabilities(origin: ServerOrigin, accessToken: String): ServerCapabilitiesDto =
        jsonResponse(authorizedGet(origin, accessToken, "api/v1/capabilities"), ServerCapabilitiesDto.serializer())

    // -- Catalog ------------------------------------------------------------

    suspend fun artists(
        origin: ServerOrigin,
        accessToken: String,
        limit: Int,
        cursor: String? = null,
        sort: String? = null,
        direction: String? = null,
    ): ListDto<ArtistDto> = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/artists") {
            addQueryParameter("limit", limit.toString())
            cursor?.let { addQueryParameter("cursor", it) }
            sort?.takeIf(String::isNotBlank)?.let {
                addQueryParameter("sort", it)
                direction?.takeIf(String::isNotBlank)?.let { value ->
                    addQueryParameter("direction", value)
                }
            }
        },
        ListDto.serializer(ArtistDto.serializer()),
    )

    suspend fun artist(
        origin: ServerOrigin,
        accessToken: String,
        id: String,
        limit: Int = 25,
        cursor: String? = null,
    ): ArtistDetailDto = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/artists/${id.encoded()}") {
            addQueryParameter("limit", limit.toString())
            cursor?.let { addQueryParameter("cursor", it) }
        },
        ArtistDetailDto.serializer(),
    )

    /**
     * Verified factual artist relationships (contract 1.6.0).
     *
     * A pre-1.6.0 deployment answers 404; callers that want additive compatibility
     * translate that status into an empty list.
     */
    suspend fun artistRelationships(
        origin: ServerOrigin,
        accessToken: String,
        artistId: String,
    ): ArtistRelationshipListDto = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/artists/${artistId.encoded()}/relationships"),
        ArtistRelationshipListDto.serializer(),
    )

    suspend fun releases(
        origin: ServerOrigin,
        accessToken: String,
        limit: Int,
        cursor: String? = null,
        sort: String? = null,
        direction: String? = null,
    ): ListDto<ReleaseDto> = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/releases") {
            addQueryParameter("limit", limit.toString())
            cursor?.let { addQueryParameter("cursor", it) }
            sort?.takeIf(String::isNotBlank)?.let {
                addQueryParameter("sort", it)
                direction?.takeIf(String::isNotBlank)?.let { value ->
                    addQueryParameter("direction", value)
                }
            }
        },
        ListDto.serializer(ReleaseDto.serializer()),
    )

    /** Album detail: the full ordered membership list, one request. */
    suspend fun release(origin: ServerOrigin, accessToken: String, id: String): ReleaseDetailDto =
        jsonResponse(
            authorizedGet(origin, accessToken, "api/v1/releases/${id.encoded()}"),
            ReleaseDetailDto.serializer(),
        )

    suspend fun tracks(
        origin: ServerOrigin,
        accessToken: String,
        limit: Int,
        cursor: String? = null,
        query: String? = null,
        artist: String? = null,
        release: String? = null,
        genre: String? = null,
        sort: String? = null,
        direction: String? = null,
    ): ListDto<TrackDto> = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/tracks") {
            addQueryParameter("limit", limit.toString())
            cursor?.let { addQueryParameter("cursor", it) }
            query?.takeIf { it.isNotBlank() }?.let { addQueryParameter("q", it) }
            artist?.takeIf { it.isNotBlank() }?.let { addQueryParameter("artist", it) }
            release?.takeIf { it.isNotBlank() }?.let { addQueryParameter("release", it) }
            genre?.takeIf { it.isNotBlank() }?.let { addQueryParameter("genre", it) }
            sort?.let { addQueryParameter("sort", it) }
            direction?.let { addQueryParameter("direction", it) }
        },
        ListDto.serializer(TrackDto.serializer()),
    )

    suspend fun track(origin: ServerOrigin, accessToken: String, id: String): TrackDetailDto =
        jsonResponse(
            authorizedGet(origin, accessToken, "api/v1/tracks/${id.encoded()}"),
            TrackDetailDto.serializer(),
        )

    /**
     * One-shot random eligible tracks (contract 1.6.0).
     *
     * The response is a [ListDto] because the server types it as `PageTrack`, but the
     * endpoint is not paged and returns at most [limit] tracks.
     */
    suspend fun randomTracks(
        origin: ServerOrigin,
        accessToken: String,
        limit: Int = 25,
        favoriteOnly: Boolean = false,
        minRating: Int = 0,
        ratingSource: String = "mine",
        minCommunityRatingCount: Int = 1,
        excludeDisliked: Boolean = true,
        excludeDislikedReleases: Boolean = true,
        excludeDislikedArtists: Boolean = true,
    ): ListDto<TrackDto> = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/tracks/random") {
            addQueryParameter("limit", limit.toString())
            if (favoriteOnly) addQueryParameter("favoriteOnly", "true")
            if (minRating > 0) addQueryParameter("minRating", minRating.toString())
            if (ratingSource != "mine") addQueryParameter("ratingSource", ratingSource)
            if (minCommunityRatingCount != 1) {
                addQueryParameter("minCommunityRatingCount", minCommunityRatingCount.toString())
            }
            addQueryParameter("excludeDisliked", excludeDisliked.toString())
            addQueryParameter("excludeDislikedReleases", excludeDislikedReleases.toString())
            addQueryParameter("excludeDislikedArtists", excludeDislikedArtists.toString())
        },
        ListDto.serializer(TrackDto.serializer()),
    )

    /**
     * Cursor-paged grouped search. `type` is `all`, `artists`, `releases` or
     * `tracks`; a continuation cursor is valid only with its matching type.
     */
    suspend fun search(
        origin: ServerOrigin,
        accessToken: String,
        query: String,
        type: String = "all",
        limit: Int = 25,
        cursor: String? = null,
    ): SearchResponseDto = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/search") {
            addQueryParameter("q", query)
            if (type != "all") addQueryParameter("type", type)
            addQueryParameter("limit", limit.toString())
            cursor?.let { addQueryParameter("cursor", it) }
        },
        SearchResponseDto.serializer(),
    )

    /** Execute one read-only MQL query; results are canonical Track summaries. */
    suspend fun mqlExecute(
        origin: ServerOrigin,
        accessToken: String,
        query: String,
        limit: Int = 100,
    ): MqlExecutionDto {
        val body = json.encodeToString(
            MqlExecuteRequestDto(query = query, limit = limit.coerceIn(1, 100)),
        )
        return jsonResponse(
            authorized(origin, accessToken, origin.api("api/v1/mql/execute"))
                .post(body.toRequestBody(jsonMediaType)).build(),
            MqlExecutionDto.serializer(),
        )
    }

    suspend fun favorites(
        origin: ServerOrigin,
        accessToken: String,
        limit: Int,
        cursor: String? = null,
    ): ListDto<TrackDto> = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/favorites") {
            addQueryParameter("limit", limit.toString())
            cursor?.let { addQueryParameter("cursor", it) }
        },
        ListDto.serializer(TrackDto.serializer()),
    )

    suspend fun favoriteArtists(
        origin: ServerOrigin,
        accessToken: String,
        limit: Int,
        cursor: String? = null,
    ): ListDto<ArtistDto> = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/favorites/artists") {
            addQueryParameter("limit", limit.toString())
            cursor?.let { addQueryParameter("cursor", it) }
        },
        ListDto.serializer(ArtistDto.serializer()),
    )

    suspend fun favoriteReleases(
        origin: ServerOrigin,
        accessToken: String,
        limit: Int,
        cursor: String? = null,
    ): ListDto<ReleaseDto> = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/favorites/releases") {
            addQueryParameter("limit", limit.toString())
            cursor?.let { addQueryParameter("cursor", it) }
        },
        ListDto.serializer(ReleaseDto.serializer()),
    )

    suspend fun artistFavorite(
        origin: ServerOrigin,
        accessToken: String,
        artistId: String,
    ): ArtistFavoriteDto = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/artists/${artistId.encoded()}/favorite"),
        ArtistFavoriteDto.serializer(),
    )

    suspend fun setArtistFavorite(
        origin: ServerOrigin,
        accessToken: String,
        artistId: String,
    ): ArtistFavoriteDto = jsonResponse(
        authorized(
            origin, accessToken, origin.api("api/v1/artists/${artistId.encoded()}/favorite"),
        ).put(ByteArray(0).toRequestBody(null)).build(),
        ArtistFavoriteDto.serializer(),
    )

    suspend fun clearArtistFavorite(
        origin: ServerOrigin,
        accessToken: String,
        artistId: String,
    ): ArtistFavoriteDto = jsonResponse(
        authorized(
            origin, accessToken, origin.api("api/v1/artists/${artistId.encoded()}/favorite"),
        ).delete().build(),
        ArtistFavoriteDto.serializer(),
    )

    suspend fun setArtistRating(
        origin: ServerOrigin,
        accessToken: String,
        artistId: String,
        rating: Int,
    ) {
        require(rating in 1..5) { "A Melodee rating is 1-5; clearing uses DELETE" }
        executeNoContent(
            authorized(
                origin, accessToken, origin.api("api/v1/artists/${artistId.encoded()}/rating"),
            ).put(json.encodeToString(RatingBodyDto(rating)).toRequestBody(jsonMediaType)).build(),
        )
    }

    suspend fun clearArtistRating(
        origin: ServerOrigin,
        accessToken: String,
        artistId: String,
    ) {
        executeNoContent(
            authorized(
                origin, accessToken, origin.api("api/v1/artists/${artistId.encoded()}/rating"),
            ).delete().build(),
        )
    }

    suspend fun setArtistDislike(origin: ServerOrigin, accessToken: String, artistId: String) {
        executeNoContent(
            authorized(
                origin, accessToken, origin.api("api/v1/artists/${artistId.encoded()}/dislike"),
            ).put(ByteArray(0).toRequestBody(null)).build(),
        )
    }

    suspend fun clearArtistDislike(origin: ServerOrigin, accessToken: String, artistId: String) {
        executeNoContent(
            authorized(
                origin, accessToken, origin.api("api/v1/artists/${artistId.encoded()}/dislike"),
            ).delete().build(),
        )
    }

    suspend fun setArtistPin(
        origin: ServerOrigin,
        accessToken: String,
        artistId: String,
    ): ArtistPinDto = jsonResponse(
        authorized(
            origin, accessToken, origin.api("api/v1/artists/${artistId.encoded()}/pin"),
        ).put(ByteArray(0).toRequestBody(null)).build(),
        ArtistPinDto.serializer(),
    )

    suspend fun clearArtistPin(
        origin: ServerOrigin,
        accessToken: String,
        artistId: String,
    ): ArtistPinDto = jsonResponse(
        authorized(
            origin, accessToken, origin.api("api/v1/artists/${artistId.encoded()}/pin"),
        ).delete().build(),
        ArtistPinDto.serializer(),
    )

    suspend fun setReleaseDislike(origin: ServerOrigin, accessToken: String, releaseId: String) {
        executeNoContent(
            authorized(
                origin, accessToken, origin.api("api/v1/releases/${releaseId.encoded()}/dislike"),
            ).put(ByteArray(0).toRequestBody(null)).build(),
        )
    }

    suspend fun clearReleaseDislike(origin: ServerOrigin, accessToken: String, releaseId: String) {
        executeNoContent(
            authorized(
                origin, accessToken, origin.api("api/v1/releases/${releaseId.encoded()}/dislike"),
            ).delete().build(),
        )
    }

    suspend fun setReleasePin(
        origin: ServerOrigin,
        accessToken: String,
        releaseId: String,
    ): ReleasePinDto = jsonResponse(
        authorized(
            origin, accessToken, origin.api("api/v1/releases/${releaseId.encoded()}/pin"),
        ).put(ByteArray(0).toRequestBody(null)).build(),
        ReleasePinDto.serializer(),
    )

    suspend fun clearReleasePin(
        origin: ServerOrigin,
        accessToken: String,
        releaseId: String,
    ): ReleasePinDto = jsonResponse(
        authorized(
            origin, accessToken, origin.api("api/v1/releases/${releaseId.encoded()}/pin"),
        ).delete().build(),
        ReleasePinDto.serializer(),
    )

    suspend fun setTrackDislike(origin: ServerOrigin, accessToken: String, trackId: String) {
        executeNoContent(
            authorized(
                origin, accessToken, origin.api("api/v1/tracks/${trackId.encoded()}/dislike"),
            ).put(ByteArray(0).toRequestBody(null)).build(),
        )
    }

    suspend fun clearTrackDislike(origin: ServerOrigin, accessToken: String, trackId: String) {
        executeNoContent(
            authorized(
                origin, accessToken, origin.api("api/v1/tracks/${trackId.encoded()}/dislike"),
            ).delete().build(),
        )
    }

    suspend fun setTrackPin(
        origin: ServerOrigin,
        accessToken: String,
        trackId: String,
    ): TrackPinDto = jsonResponse(
        authorized(
            origin, accessToken, origin.api("api/v1/tracks/${trackId.encoded()}/pin"),
        ).put(ByteArray(0).toRequestBody(null)).build(),
        TrackPinDto.serializer(),
    )

    suspend fun clearTrackPin(
        origin: ServerOrigin,
        accessToken: String,
        trackId: String,
    ): TrackPinDto = jsonResponse(
        authorized(
            origin, accessToken, origin.api("api/v1/tracks/${trackId.encoded()}/pin"),
        ).delete().build(),
        TrackPinDto.serializer(),
    )

    suspend fun releaseFavorite(
        origin: ServerOrigin,
        accessToken: String,
        releaseId: String,
    ): ReleaseFavoriteDto = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/releases/${releaseId.encoded()}/favorite"),
        ReleaseFavoriteDto.serializer(),
    )

    suspend fun setReleaseFavorite(
        origin: ServerOrigin,
        accessToken: String,
        releaseId: String,
    ): ReleaseFavoriteDto = jsonResponse(
        authorized(
            origin, accessToken, origin.api("api/v1/releases/${releaseId.encoded()}/favorite"),
        ).put(ByteArray(0).toRequestBody(null)).build(),
        ReleaseFavoriteDto.serializer(),
    )

    suspend fun clearReleaseFavorite(
        origin: ServerOrigin,
        accessToken: String,
        releaseId: String,
    ): ReleaseFavoriteDto = jsonResponse(
        authorized(
            origin, accessToken, origin.api("api/v1/releases/${releaseId.encoded()}/favorite"),
        ).delete().build(),
        ReleaseFavoriteDto.serializer(),
    )

    suspend fun setReleaseRating(
        origin: ServerOrigin,
        accessToken: String,
        releaseId: String,
        rating: Int,
    ) {
        require(rating in 1..5) { "A Melodee rating is 1-5; clearing uses DELETE" }
        executeNoContent(
            authorized(
                origin, accessToken, origin.api("api/v1/releases/${releaseId.encoded()}/rating"),
            ).put(json.encodeToString(RatingBodyDto(rating)).toRequestBody(jsonMediaType)).build(),
        )
    }

    suspend fun clearReleaseRating(
        origin: ServerOrigin,
        accessToken: String,
        releaseId: String,
    ) {
        executeNoContent(
            authorized(
                origin, accessToken, origin.api("api/v1/releases/${releaseId.encoded()}/rating"),
            ).delete().build(),
        )
    }

    suspend fun ratedArtists(
        origin: ServerOrigin,
        accessToken: String,
        limit: Int,
        cursor: String? = null,
        minRating: Int = 1,
        maxRating: Int = 5,
    ): ListDto<RatedArtistDto> = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/ratings/artists") {
            addQueryParameter("limit", limit.toString())
            addQueryParameter("minRating", minRating.toString())
            addQueryParameter("maxRating", maxRating.toString())
            cursor?.let { addQueryParameter("cursor", it) }
        },
        ListDto.serializer(RatedArtistDto.serializer()),
    )

    suspend fun ratedReleases(
        origin: ServerOrigin,
        accessToken: String,
        limit: Int,
        cursor: String? = null,
        minRating: Int = 1,
        maxRating: Int = 5,
    ): ListDto<RatedReleaseDto> = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/ratings/releases") {
            addQueryParameter("limit", limit.toString())
            addQueryParameter("minRating", minRating.toString())
            addQueryParameter("maxRating", maxRating.toString())
            cursor?.let { addQueryParameter("cursor", it) }
        },
        ListDto.serializer(RatedReleaseDto.serializer()),
    )

    suspend fun recent(origin: ServerOrigin, accessToken: String, limit: Int): RecentPageDto =
        jsonResponse(
            authorizedGet(origin, accessToken, "api/v1/history/recent") {
                addQueryParameter("limit", limit.toString())
            },
            RecentPageDto.serializer(),
        )

    // -- Stats -------------------------------------------------------------

    /**
     * Instance-wide catalog totals.
     *
     * This operation was added after the audited 1.3.0 contract. A 404 means the
     * connected server predates it; the stats panel treats that section as absent.
     */
    suspend fun catalogStats(origin: ServerOrigin, accessToken: String): CatalogStatsDto =
        jsonResponse(
            authorizedGet(origin, accessToken, "api/v1/stats/catalog", noCache = true),
            CatalogStatsDto.serializer(),
        )

    /**
     * Account-scoped listening totals and charts. Omit the range for the server's
     * default 30-day window. The request bypasses caches so a manual refresh is
     * an up-to-the-minute read rather than a stale envelope.
     */
    suspend fun listeningStats(
        origin: ServerOrigin,
        accessToken: String,
        timezone: String,
        fromMillis: Long? = null,
        toMillis: Long? = null,
        limit: Int = 10,
    ): ListeningStatsDto = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/stats/listening", noCache = true) {
            fromMillis?.let { addQueryParameter("fromMillis", it.toString()) }
            toMillis?.let { addQueryParameter("toMillis", it.toString()) }
            addQueryParameter("timezone", timezone)
            addQueryParameter("limit", limit.toString())
        },
        ListeningStatsDto.serializer(),
    )

    /** Complete account listener state; only its array sizes feed the stats panel. */
    suspend fun userStateExport(origin: ServerOrigin, accessToken: String): UserStateExportDto =
        jsonResponse(
            authorizedGet(origin, accessToken, "api/v1/user-state/export", noCache = true),
            UserStateExportDto.serializer(),
        )

    suspend fun playlists(
        origin: ServerOrigin,
        accessToken: String,
        limit: Int,
        cursor: String? = null,
    ): ListDto<PlaylistDto> = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/playlists") {
            addQueryParameter("limit", limit.toString())
            cursor?.let { addQueryParameter("cursor", it) }
        },
        ListDto.serializer(PlaylistDto.serializer()),
    )

    suspend fun playlist(
        origin: ServerOrigin,
        accessToken: String,
        id: String,
        limit: Int = 100,
        cursor: String? = null,
    ): PlaylistDetailDto = jsonResponse(
        authorizedGet(origin, accessToken, "api/v1/playlists/${id.encoded()}") {
            addQueryParameter("limit", limit.toString())
            cursor?.let { addQueryParameter("cursor", it) }
        },
        PlaylistDetailDto.serializer(),
    )

    /**
     * Begin a short-lived bounded evaluation and read its result count.
     *
     * The caller cancels the returned evaluation id when it is done so the account
     * does not accumulate live evaluation sessions.
     */
    suspend fun createPlaylistEvaluation(
        origin: ServerOrigin,
        accessToken: String,
        playlistId: String,
        revision: Long,
        idempotencyKey: String,
        pageSize: Int = 1,
    ): PlaylistEvaluationPageDto {
        val body = json.encodeToString(
            PlaylistEvaluationCreateDto(
                revision = revision,
                mode = "explicit",
                pageSize = pageSize.coerceIn(1, 100),
            ),
        )
        return jsonResponse(
            authorized(
                origin,
                accessToken,
                origin.api("api/v1/playlists/${playlistId.encoded()}/evaluations"),
            )
                .header("Idempotency-Key", idempotencyKey)
                .post(body.toRequestBody(jsonMediaType)).build(),
            PlaylistEvaluationPageDto.serializer(),
        )
    }

    /** Release one short-lived evaluation session created for a count read. */
    suspend fun deletePlaylistEvaluation(
        origin: ServerOrigin,
        accessToken: String,
        evaluationId: String,
    ) {
        executeNoContent(
            authorized(
                origin,
                accessToken,
                origin.api("api/v1/playlist-evaluations/${evaluationId.encoded()}"),
            ).delete().build(),
        )
    }

    /** Create or append playlist entries idempotently (native contract 1.6.0). */
    suspend fun importPlaylist(
        origin: ServerOrigin,
        accessToken: String,
        request: PlaylistImportRequestDto,
    ): PlaylistImportResultDto {
        val body = json.encodeToString(request)
        return jsonResponse(
            authorized(origin, accessToken, origin.api("api/v1/playlists/import"))
                .post(body.toRequestBody(jsonMediaType)).build(),
            PlaylistImportResultDto.serializer(),
        )
    }

    /** Append one occurrence to an existing playlist under a revision guard. */
    suspend fun addPlaylistEntry(
        origin: ServerOrigin,
        accessToken: String,
        playlistId: String,
        revision: Long,
        trackId: String,
    ): PlaylistAddedEntryDto {
        val body = json.encodeToString(PlaylistEntryCreateDto(revision = revision, trackId = trackId))
        return jsonResponse(
            authorized(
                origin,
                accessToken,
                origin.api("api/v1/playlists/${playlistId.encoded()}/entries"),
            ).post(body.toRequestBody(jsonMediaType)).build(),
            PlaylistAddedEntryDto.serializer(),
        )
    }

    // -- Listener state -----------------------------------------------------

    suspend fun listenerState(origin: ServerOrigin, accessToken: String, trackId: String): ListenerStateDto =
        jsonResponse(
            authorizedGet(origin, accessToken, "api/v1/tracks/${trackId.encoded()}/listener-state"),
            ListenerStateDto.serializer(),
        )

    suspend fun setFavorite(origin: ServerOrigin, accessToken: String, trackId: String): FavoriteDto =
        jsonResponse(
            authorized(origin, accessToken, origin.api("api/v1/tracks/${trackId.encoded()}/favorite"))
                .put(ByteArray(0).toRequestBody(null)).build(),
            FavoriteDto.serializer(),
        )

    suspend fun clearFavorite(origin: ServerOrigin, accessToken: String, trackId: String): FavoriteDto =
        jsonResponse(
            authorized(origin, accessToken, origin.api("api/v1/tracks/${trackId.encoded()}/favorite"))
                .delete().build(),
            FavoriteDto.serializer(),
        )

    suspend fun setRating(origin: ServerOrigin, accessToken: String, trackId: String, rating: Int) {
        require(rating in 1..5) { "A Melodee rating is 1-5; clearing uses DELETE" }
        val body = json.encodeToString(RatingBodyDto(rating))
        executeNoContent(
            authorized(origin, accessToken, origin.api("api/v1/tracks/${trackId.encoded()}/rating"))
                .put(body.toRequestBody(jsonMediaType)).build(),
        )
    }

    suspend fun clearRating(origin: ServerOrigin, accessToken: String, trackId: String) {
        executeNoContent(
            authorized(origin, accessToken, origin.api("api/v1/tracks/${trackId.encoded()}/rating"))
                .delete().build(),
        )
    }

    // -- Playback reporting -------------------------------------------------

    suspend fun reportPlay(origin: ServerOrigin, accessToken: String, play: PlayRequestDto): PlayResponseDto {
        val body = json.encodeToString(play)
        return jsonResponse(
            authorized(origin, accessToken, origin.api("api/v1/plays"))
                .post(body.toRequestBody(jsonMediaType)).build(),
            PlayResponseDto.serializer(),
        )
    }

    // -- Media transport ----------------------------------------------------

    /**
     * The direct, authenticated byte endpoint. No JSON call mints a URL first.
     *
     * [assetId] pins an already-started playback to the exact immutable asset the
     * server reported, so a preferred-asset change cannot splice representations.
     */
    fun streamUrl(origin: ServerOrigin, trackId: String, assetId: String? = null): HttpUrl =
        origin.api("api/v1/tracks/${trackId.encoded()}/stream").newBuilder().apply {
            assetId?.let { addQueryParameter("asset", it) }
        }.build()

    /** Artwork is public on the configured origin; credentials are not attached. */
    fun artworkUrl(origin: ServerOrigin, ownerKind: String, ownerId: String): HttpUrl =
        origin.api("api/v1/artworks/${ownerKind.encoded()}/${ownerId.encoded()}")

    // -- Internals ----------------------------------------------------------

    private fun authorizedGet(
        origin: ServerOrigin,
        accessToken: String,
        path: String,
        noCache: Boolean = false,
        query: HttpUrl.Builder.() -> Unit = {},
    ): Request {
        val url = origin.api(path).newBuilder().apply(query).build()
        val builder = authorized(origin, accessToken, url).get()
        if (noCache) {
            builder.header("Cache-Control", "no-cache, no-store").header("Pragma", "no-cache")
        }
        return builder.build()
    }

    private fun authorized(origin: ServerOrigin, accessToken: String, url: HttpUrl): Request.Builder {
        require(OriginPolicy.isSameOrigin(origin, url)) {
            "Refusing to attach a credential to a foreign origin"
        }
        return Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $accessToken")
    }

    private suspend fun <T> jsonResponse(
        request: Request,
        deserializer: kotlinx.serialization.DeserializationStrategy<T>,
    ): T = withContext(Dispatchers.IO) {
        val response = client.newCall(request).await()
        response.use {
            val text = it.body.string()
            if (!it.isSuccessful) throw parseError(it.code, text)
            try {
                json.decodeFromString(deserializer, text)
            } catch (error: SerializationException) {
                throw ApiProtocolException("Could not parse Melodee response", error)
            }
        }
    }

    private suspend fun executeNoContent(request: Request) = withContext(Dispatchers.IO) {
        client.newCall(request).await().use {
            if (!it.isSuccessful) throw parseError(it.code, it.body.string())
        }
    }

    private fun parseError(status: Int, body: String): ApiException {
        val code = errorCode(body).ifBlank { if (status == 401) "unauthorized" else "http_$status" }
        val message = errorMessage(body)
        return if (status == 401) {
            UnauthorizedApiException(status, code, message)
        } else if (status == 403) {
            ForbiddenApiException(status, code, message)
        } else {
            ApiException(status, code, message)
        }
    }

    private fun errorCode(body: String): String = runCatching {
        json.decodeFromString(ErrorEnvelopeDto.serializer(), body).error?.code
            ?: json.decodeFromString(LegacyApiErrorDto.serializer(), body).code
    }.getOrNull().orEmpty()

    private fun errorMessage(body: String): String = runCatching {
        json.decodeFromString(ErrorEnvelopeDto.serializer(), body).error?.message
            ?: json.decodeFromString(LegacyApiErrorDto.serializer(), body).message
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Request failed"

    private class WriteTrackingListener : EventListener() {
        @Volatile var requestWritten = false

        override fun requestHeadersStart(call: Call) {
            requestWritten = true
        }

        override fun requestBodyStart(call: Call) {
            requestWritten = true
        }
    }

    private companion object {
        fun String.encoded(): String = java.net.URLEncoder.encode(this, "UTF-8")
    }
}

@kotlinx.serialization.Serializable
private data class RefreshRequestDto(val refreshToken: String)

@kotlinx.serialization.Serializable
private data class SessionRefreshDto(
    val accessToken: String = "",
    val token: String? = null,
    val tokenType: String = "Bearer",
    @kotlinx.serialization.Serializable(with = FlexibleLongSerializer::class) val expiresAtMillis: Long = 0,
    @kotlinx.serialization.Serializable(with = FlexibleLongSerializer::class) val rotateAtMillis: Long = 0,
    @kotlinx.serialization.Serializable(with = FlexibleLongSerializer::class) val sessionExpiresAtMillis: Long = 0,
    val accountId: String? = null,
)

private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isCancelled) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response)
        }
    })
    continuation.invokeOnCancellation { cancel() }
}

/** Request timeout for non-streaming API calls; the audio path owns its own. */
internal fun defaultApiClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .callTimeout(45, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .build()
