package org.melodee.android.live.api

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/*
 * DTOs mirror `melodee/api/openapi/v1/openapi.json` (contract 1.1.0) and the
 * handlers/DTO structs in `api/src/http/api/`. Field names are camelCase as the
 * server serialises them; every optional field defaults so an additive server
 * change cannot break a whole listing.
 *
 * There is deliberately no Album/Song/Starred/SetRating DTO here: those legacy
 * routes do not exist in the current server. Releases, Tracks, memberships,
 * favourites, ratings, history and cursor pages replace them.
 */

@OptIn(ExperimentalSerializationApi::class)
private fun Decoder.element(): JsonElement? = (this as? JsonDecoder)?.decodeJsonElement()

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.contentOrNull

/** Accept a JSON number or a numeric string for defensive tolerance. */
object FlexibleLongSerializer : KSerializer<Long> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("MelodeeFlexibleLong", PrimitiveKind.LONG)

    override fun deserialize(decoder: Decoder): Long {
        val element = decoder.element() ?: return decoder.decodeLong()
        return element.asText()?.toDoubleOrNull()?.toLong() ?: 0L
    }

    override fun serialize(encoder: Encoder, value: Long) = encoder.encodeLong(value)
}

object FlexibleIntSerializer : KSerializer<Int> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("MelodeeFlexibleInt", PrimitiveKind.INT)

    override fun deserialize(decoder: Decoder): Int {
        val element = decoder.element() ?: return decoder.decodeInt()
        return element.asText()?.toDoubleOrNull()?.toInt() ?: 0
    }

    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
}

// ---------------------------------------------------------------------------
// Errors
// ---------------------------------------------------------------------------

/**
 * Current server error envelope: `{"error":{"code","message","fields"}}`.
 *
 * Older captures used a flat `{"code","message","correlationId"}` body. Both are
 * parsed so an operator running a mixed deployment gets a machine code instead of
 * a generic "request failed".
 */
@Serializable
data class ErrorEnvelopeDto(val error: ErrorDetailDto? = null)

@Serializable
data class ErrorDetailDto(
    val code: String = "unknown",
    val message: String = "Request failed",
    val fields: List<ErrorFieldDto> = emptyList(),
) {
    override fun toString(): String = "ErrorDetailDto(code=$code)"
}

@Serializable
data class ErrorFieldDto(val field: String = "", val message: String = "")

@Serializable
data class LegacyApiErrorDto(
    val code: String = "unknown",
    val message: String = "Request failed",
    val correlationId: String? = null,
) {
    override fun toString(): String = "LegacyApiErrorDto(code=$code)"
}

// ---------------------------------------------------------------------------
// Public authentication capability discovery
// ---------------------------------------------------------------------------

@Serializable
data class MethodCapabilityDto(val enabled: Boolean = false)

@Serializable
data class PasskeyCapabilityDto(
    val enabled: Boolean = false,
    val rpId: String? = null,
    val origin: String? = null,
    val protectedStorageWritable: Boolean = false,
)

@Serializable
data class GoogleCapabilityDto(
    val enabled: Boolean = false,
    val browserReturnUrl: String? = null,
)

/**
 * `GET /api/v1/auth/capabilities` — public, pre-login discovery.
 *
 * It reports which interactive methods a deployment configured. Device
 * authorization is not advertised here, so the Android client must not treat a
 * missing flag as "device grant disabled"; the grant is registered by client id.
 */
@Serializable
data class AuthCapabilitiesDto(
    val magicLink: MethodCapabilityDto = MethodCapabilityDto(),
    val recovery: MethodCapabilityDto = MethodCapabilityDto(),
    val passkey: PasskeyCapabilityDto = PasskeyCapabilityDto(),
    val google: GoogleCapabilityDto = GoogleCapabilityDto(),
    val browserSessions: Boolean = true,
    val bootstrap: String = "unknown",
)

// ---------------------------------------------------------------------------
// Device authorization grant
// ---------------------------------------------------------------------------

@Serializable
data class DeviceCodeRequestDto(val clientId: String, val scopes: List<String>)

@Serializable
data class DeviceCodeDto(
    val deviceCode: String = "",
    val userCode: String = "",
    val verificationUri: String = "",
    @Serializable(with = FlexibleLongSerializer::class) val expiresIn: Long = 0,
    @Serializable(with = FlexibleIntSerializer::class) val interval: Int = 5,
)

@Serializable
data class DeviceTokenRequestDto(val clientId: String, val deviceCode: String)

@Serializable
data class DeviceTokenDto(
    val accessToken: String = "",
    val tokenType: String = "Bearer",
    @Serializable(with = FlexibleLongSerializer::class) val expiresIn: Long = 0,
    val scopes: List<String> = emptyList(),
) {
    override fun toString(): String = "DeviceTokenDto(scopes=$scopes, credentials=<redacted>)"
}

// ---------------------------------------------------------------------------
// Principal and server capabilities
// ---------------------------------------------------------------------------

@Serializable
data class PrincipalDto(
    val accountId: String = "",
    val displayName: String = "",
    val status: String = "unknown",
    val capabilities: List<String> = emptyList(),
    val automationScopes: List<String>? = null,
    val authenticatedAtMillis: Long? = null,
    /** Additive on newer servers: current custom-avatar revision, when present. */
    val avatarRevision: Int? = null,
) {
    override fun toString(): String = "PrincipalDto(accountId=$accountId, status=$status, scopes=$automationScopes)"
}

@Serializable
data class ServerCapabilitiesDto(
    val apiVersion: String = "",
    val serverVersion: String = "",
    val authentication: List<String> = emptyList(),
    /**
     * Melodee 1.18+ server configuration. Older servers omit the default; both
     * fields keep the historical 25/100 bounds until a server says otherwise.
     */
    @Serializable(with = FlexibleIntSerializer::class) val defaultPageSize: Int = 25,
    @Serializable(with = FlexibleIntSerializer::class) val maxPageSize: Int = 100,
    val rangeStreaming: Boolean = true,
    val streamValidator: String = "sha256",
    @Serializable(with = FlexibleIntSerializer::class) val playPolicyRevision: Int = 1,
    @Serializable(with = FlexibleLongSerializer::class) val playMinimumPlayedMs: Long = 30_000,
    @Serializable(with = FlexibleIntSerializer::class) val playMinimumFractionBasisPoints: Int = 5_000,
    /**
     * Additive feature flags from newer servers. Defaults keep a pre-change
     * deployment on the app's fallback paths instead of silently ignoring a filter.
     */
    val trackContext: Boolean = false,
    val mixFilters: Boolean = false,
    val communityRatings: Boolean = false,
    val favoritesReleases: Boolean = false,
    val accountAvatar: Boolean = false,
    /** Present when the server supports bounded dynamic-playlist evaluations. */
    val dynamicPlaylists: DynamicPlaylistCapabilitiesDto? = null,
    /** Additive list-level dynamic count summaries. */
    val playlistListCounts: Boolean = false,
    /** Additive stable cursor pagination for seeded shuffle sources. */
    val seededRandomPaging: Boolean = false,
    /** Additive explicit native playback presence and threshold reporting. */
    val nativePlaybackPresence: Boolean = false,
)

@Serializable
data class DynamicPlaylistCapabilitiesDto(
    val definitionSchemaVersion: String = "",
    val snapshotSchemaVersion: String = "",
    val supportedOrders: List<String> = emptyList(),
    @Serializable(with = FlexibleIntSerializer::class) val maxTracks: Int = 100,
    @Serializable(with = FlexibleIntSerializer::class) val maxPageSize: Int = 100,
    @Serializable(with = FlexibleIntSerializer::class) val evaluationTtlSeconds: Int = 60,
)

// ---------------------------------------------------------------------------
// Catalog
// ---------------------------------------------------------------------------

@Serializable
data class ArtistDto(val id: String = "", val name: String = "")

@Serializable
data class ArtistAliasDto(val name: String = "", val scope: String = "")

@Serializable
data class ArtistDetailDto(
    val id: String = "",
    val name: String = "",
    val kind: String = "",
    val sortName: String? = null,
    @Serializable(with = FlexibleLongSerializer::class) val revision: Long = 0,
    val aliases: List<ArtistAliasDto> = emptyList(),
    val releases: ListDto<ReleaseDto> = ListDto(),
    @Serializable(with = FlexibleLongSerializer::class) val releaseCount: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val trackCreditCount: Long = 0,
    val listenerState: ListenerStateDto? = null,
)

/**
 * `GET /api/v1/artists/{artist_id}/relationships` (contract 1.6.0).
 *
 * The server exposes only verified factual relationships on the public route.
 * Provenance/evidence fields remain in the admin representation; unknown additive
 * fields are ignored by [MelodeeJson].
 */
@Serializable
data class ArtistRelationshipDto(
    val id: String = "",
    val direction: String = "",
    val relationshipType: String = "",
    val label: String = "",
    val sourceArtistId: String = "",
    val targetArtistId: String = "",
    val relatedArtistId: String = "",
    val relatedArtistName: String = "",
    val relatedArtistRetired: Boolean = false,
    val startYear: Int? = null,
    val startMonth: Int? = null,
    val startDay: Int? = null,
    val endYear: Int? = null,
    val endMonth: Int? = null,
    val endDay: Int? = null,
    val ended: Boolean = false,
    val verificationStatus: String = "",
    val verifiedBy: String? = null,
    val verifiedAtMillis: Long? = null,
    val notes: String? = null,
    @Serializable(with = FlexibleLongSerializer::class) val createdAtMillis: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val updatedAtMillis: Long = 0,
)

@Serializable
data class ArtistRelationshipListDto(
    val items: List<ArtistRelationshipDto> = emptyList(),
)

@Serializable
data class ReleaseDto(
    val id: String = "",
    val title: String = "",
    val kind: String = "real",
    val classification: String = "",
    @Serializable(with = FlexibleIntSerializer::class) val originalYear: Int = 0,
    @Serializable(with = FlexibleLongSerializer::class) val revision: Long = 0,
    val mainArtist: ArtistDto = ArtistDto(),
    /** Whether the Release has a current primary artwork (1.15.0). */
    val hasPrimaryArtwork: Boolean? = null,
)

@Serializable
data class TrackDto(
    val id: String = "",
    val title: String = "",
    /** `0` when the server omitted the field (no verified preferred-asset duration). */
    @Serializable(with = FlexibleLongSerializer::class) val durationMs: Long = 0,
    val favorite: Boolean = false,
    /**
     * Additive display context from newer servers. Older servers omit these, so
     * every field stays nullable/defaulted and the mapper keeps its fallback path.
     */
    val artistId: String? = null,
    val artistName: String? = null,
    val releaseId: String? = null,
    val releaseTitle: String? = null,
    val releaseYear: Int? = null,
)

@Serializable
data class TrackRefDto(val id: String = "", val title: String = "")

@Serializable
data class MembershipDto(
    val id: String = "",
    @Serializable(with = FlexibleIntSerializer::class) val discNumber: Int = 1,
    @Serializable(with = FlexibleIntSerializer::class) val position: Int = 0,
    val isAddition: Boolean = false,
    val displayTitle: String? = null,
    val track: TrackRefDto = TrackRefDto(),
)

@Serializable
data class ReleaseDetailDto(
    val id: String = "",
    val title: String = "",
    val kind: String = "real",
    val classification: String = "",
    @Serializable(with = FlexibleIntSerializer::class) val originalYear: Int = 0,
    @Serializable(with = FlexibleLongSerializer::class) val revision: Long = 0,
    val mainArtist: ArtistDto = ArtistDto(),
    val tracks: List<MembershipDto> = emptyList(),
    val listenerState: ListenerStateDto? = null,
    /** Whether the Release has a current primary artwork (1.15.0). */
    val hasPrimaryArtwork: Boolean? = null,
    /** Complete membership count and runtime metadata (1.11.0+). */
    @Serializable(with = FlexibleLongSerializer::class) val trackCount: Long = 0,
    val runtimeMs: Long? = null,
    @Serializable(with = FlexibleLongSerializer::class) val runtimeKnownTrackCount: Long = 0,
)

@Serializable
data class PreferredAssetDto(
    val id: String = "",
    val format: String = "",
    /** Immutable content digest: the strong cache/cache-validator identity. */
    val digest: String = "",
    val playable: Boolean = false,
    val streamUrl: String = "",
)

@Serializable
data class TrackCreditDto(
    val artistId: String = "",
    val artistName: String = "",
    val role: String = "",
    @Serializable(with = FlexibleIntSerializer::class) val position: Int = 0,
    val billingText: String? = null,
)

@Serializable
data class TrackMembershipDto(
    val id: String = "",
    val releaseId: String = "",
    val releaseTitle: String = "",
    val releaseKind: String = "",
    @Serializable(with = FlexibleIntSerializer::class) val discNumber: Int = 1,
    @Serializable(with = FlexibleIntSerializer::class) val position: Int = 0,
    val isAddition: Boolean = false,
    val displayTitle: String? = null,
    /** Additive on newer servers; 0/null lets the client fall back safely. */
    val releaseYear: Int? = null,
)

@Serializable
data class TrackDetailDto(
    val id: String = "",
    val title: String = "",
    @Serializable(with = FlexibleLongSerializer::class) val durationMs: Long = 0,
    val favorite: Boolean = false,
    @Serializable(with = FlexibleLongSerializer::class) val revision: Long = 0,
    val preferredAsset: PreferredAssetDto? = null,
    val genres: List<String> = emptyList(),
    val credits: List<TrackCreditDto> = emptyList(),
    val memberships: List<TrackMembershipDto> = emptyList(),
    @Serializable(with = FlexibleLongSerializer::class) val membershipTotal: Long = 0,
    val membershipsTruncated: Boolean = false,
    val listenerState: ListenerStateDto? = null,
)

@Serializable
data class ListDto<T>(val items: List<T> = emptyList(), val nextCursor: String? = null)

@Serializable
data class SearchResponseDto(
    val artists: List<ArtistDto> = emptyList(),
    val releases: List<ReleaseDto> = emptyList(),
    val tracks: List<TrackDto> = emptyList(),
    val nextCursors: SearchCursorsDto = SearchCursorsDto(),
    /** Complete match totals per type (1.16.0); absent on older servers. */
    val counts: SearchCountsDto? = null,
)

@Serializable
data class SearchCursorsDto(
    val artists: String? = null,
    val releases: String? = null,
    val tracks: String? = null,
)

@Serializable
data class SearchCountsDto(
    val artists: Long? = null,
    val releases: Long? = null,
    val tracks: Long? = null,
)

/** Read-only MQL execution against canonical Tracks (contract 1.6.0). */
@Serializable
data class MqlExecuteRequestDto(val query: String, val limit: Int = 100)

@Serializable
data class MqlExecutionDto(
    val items: List<TrackDto> = emptyList(),
    val nextCursor: String? = null,
)

// ---------------------------------------------------------------------------
// Listener state
// ---------------------------------------------------------------------------

@Serializable
data class ListenerStateDto(
    val favorite: Boolean = false,
    val rating: Int? = null,
    val disliked: Boolean = false,
    val pinned: Boolean = false,
)

@Serializable
data class FavoriteDto(val trackId: String = "", val favorite: Boolean = false)

@Serializable
data class ArtistFavoriteDto(val artistId: String = "", val favorite: Boolean = false)

@Serializable
data class ReleaseFavoriteDto(val releaseId: String = "", val favorite: Boolean = false)

@Serializable
data class ArtistPinDto(val artistId: String = "", val pinned: Boolean = false)

@Serializable
data class ReleasePinDto(val releaseId: String = "", val pinned: Boolean = false)

@Serializable
data class TrackPinDto(val trackId: String = "", val pinned: Boolean = false)

@Serializable
data class RatedArtistDto(
    val id: String = "",
    val name: String = "",
    @Serializable(with = FlexibleIntSerializer::class) val rating: Int = 0,
    @Serializable(with = FlexibleLongSerializer::class) val ratedAtMillis: Long = 0,
)

@Serializable
data class RatedReleaseDto(
    val id: String = "",
    val title: String = "",
    val mainArtist: String = "",
    @Serializable(with = FlexibleIntSerializer::class) val rating: Int = 0,
    @Serializable(with = FlexibleLongSerializer::class) val ratedAtMillis: Long = 0,
)

@Serializable
data class RatingBodyDto(val rating: Int)

// ---------------------------------------------------------------------------
// History and playback reporting
// ---------------------------------------------------------------------------

@Serializable
data class RecentTrackDto(
    val trackId: String = "",
    val title: String = "",
    @Serializable(with = FlexibleLongSerializer::class) val lastPlayedAtMillis: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val playCount: Long = 0,
    val artistId: String? = null,
    val artistName: String? = null,
    val releaseId: String? = null,
    val releaseTitle: String? = null,
    val releaseYear: Int? = null,
)

@Serializable
data class RecentPageDto(val items: List<RecentTrackDto> = emptyList())

@Serializable
data class HistoryEventDto(
    val id: String = "",
    val trackId: String = "",
    val title: String = "",
    @Serializable(with = FlexibleLongSerializer::class) val occurredAtMillis: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val playedMillis: Long = 0,
    val source: String = "",
)

@Serializable
data class HistoryPageDto(
    val items: List<HistoryEventDto> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class PlayRequestDto(
    val eventId: String,
    val trackId: String,
    val playedMs: Long,
    val completion: String,
    val occurredAtMillis: Long? = null,
)

@Serializable
data class PlayResponseDto(
    val eventId: String = "",
    val trackId: String = "",
    val qualification: String = "unknown_coverage",
    val reason: String? = null,
    val recorded: Boolean = false,
    @Serializable(with = FlexibleIntSerializer::class) val policyRevision: Int = 1,
)

/**
 * Native playback presence is observational, not a play fact. [playedMs] is the
 * cumulative listening time for this occurrence and is separate from the seek
 * position. It never creates a listening event.
 */
@Serializable
data class PlaybackPresenceRequestDto(
    val trackId: String,
    val playbackId: String,
    @Serializable(with = FlexibleLongSerializer::class) val positionMs: Long,
    @Serializable(with = FlexibleLongSerializer::class) val playedMs: Long,
    val state: String,
)

// ---------------------------------------------------------------------------
// Stats dashboard
// ---------------------------------------------------------------------------

/**
 * `GET /api/v1/stats/catalog` — instance-wide totals.
 *
 * The current server publishes this additively after contract 1.3.0. Older servers
 * return 404 and the client simply omits the catalog section.
 */
@Serializable
data class CatalogStatsDto(
    @Serializable(with = FlexibleLongSerializer::class) val plays: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val artists: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val releases: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val tracks: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val totalDurationMs: Long = 0,
)

@Serializable
data class ListeningTotalsDto(
    @Serializable(with = FlexibleLongSerializer::class) val plays: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val playedMillis: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val distinctTracks: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val distinctArtists: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val distinctReleases: Long = 0,
)

@Serializable
data class ListeningDayDto(
    val date: String = "",
    @Serializable(with = FlexibleLongSerializer::class) val plays: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val playedMillis: Long = 0,
)

@Serializable
data class TrackChartRowDto(
    val trackId: String = "",
    val title: String = "",
    @Serializable(with = FlexibleLongSerializer::class) val plays: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val playedMillis: Long = 0,
)

@Serializable
data class ArtistChartRowDto(
    val artistId: String = "",
    val name: String = "",
    @Serializable(with = FlexibleLongSerializer::class) val plays: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val playedMillis: Long = 0,
)

@Serializable
data class ReleaseChartRowDto(
    val releaseId: String = "",
    val title: String = "",
    @Serializable(with = FlexibleLongSerializer::class) val plays: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val playedMillis: Long = 0,
)

/** `GET /api/v1/stats/listening` — account-scoped, timezone-aware report. */
@Serializable
data class ListeningStatsDto(
    @Serializable(with = FlexibleLongSerializer::class) val fromMillis: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val toMillis: Long = 0,
    val timezone: String = "UTC",
    val totals: ListeningTotalsDto = ListeningTotalsDto(),
    val days: List<ListeningDayDto> = emptyList(),
    val topTracks: List<TrackChartRowDto> = emptyList(),
    val topArtists: List<ArtistChartRowDto> = emptyList(),
    val topReleases: List<ReleaseChartRowDto> = emptyList(),
)

/**
 * `GET /api/v1/user-state/export` — the account's complete portable listener state.
 *
 * Only the array sizes matter for the stats panel, so the members stay opaque
 * `JsonElement`s. Unknown/new categories cannot break the whole export.
 */
@Serializable
data class UserStateExportDto(
    val document: UserStateDocumentDto = UserStateDocumentDto(),
    val digest: String = "",
)

/** A portable Track reference; newer servers add release/artist identity. */
@Serializable
data class PortableTrackRefDto(
    val trackId: String? = null,
    val legacyRef: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val release: String? = null,
    val durationMs: Long? = null,
    val releaseId: String? = null,
    val releaseYear: Int? = null,
    val artistId: String? = null,
)

@Serializable
data class PortableReleaseRefDto(
    val releaseId: String? = null,
    val legacyRef: String? = null,
    val title: String? = null,
    val artist: String? = null,
)

@Serializable
data class PortableArtistRefDto(
    val artistId: String? = null,
    val legacyRef: String? = null,
    val name: String? = null,
)

@Serializable
data class PortableFavoriteDto(val track: PortableTrackRefDto = PortableTrackRefDto())

@Serializable
data class PortableRatingDto(
    val track: PortableTrackRefDto = PortableTrackRefDto(),
    val rating: Int = 0,
)

@Serializable
data class PortableDislikeDto(val track: PortableTrackRefDto = PortableTrackRefDto())

@Serializable
data class PortableArtistFavoriteDto(val artist: PortableArtistRefDto = PortableArtistRefDto())

@Serializable
data class PortableArtistRatingDto(
    val artist: PortableArtistRefDto = PortableArtistRefDto(),
    val rating: Int = 0,
)

@Serializable
data class PortableReleaseFavoriteDto(val release: PortableReleaseRefDto = PortableReleaseRefDto())

@Serializable
data class PortableReleaseRatingDto(
    val release: PortableReleaseRefDto = PortableReleaseRefDto(),
    val rating: Int = 0,
)

@Serializable
data class PortableArtistDislikeDto(val artist: PortableArtistRefDto = PortableArtistRefDto())

@Serializable
data class PortableReleaseDislikeDto(val release: PortableReleaseRefDto = PortableReleaseRefDto())

@Serializable
data class PortableTrackPinDto(val track: PortableTrackRefDto = PortableTrackRefDto())

@Serializable
data class PortableArtistPinDto(val artist: PortableArtistRefDto = PortableArtistRefDto())

@Serializable
data class PortableReleasePinDto(val release: PortableReleaseRefDto = PortableReleaseRefDto())

@Serializable
data class UserStateDocumentDto(
    val schema: String = "",
    val favorites: List<PortableFavoriteDto> = emptyList(),
    val ratings: List<PortableRatingDto> = emptyList(),
    val dislikes: List<PortableDislikeDto> = emptyList(),
    val artistFavorites: List<PortableArtistFavoriteDto> = emptyList(),
    val artistRatings: List<PortableArtistRatingDto> = emptyList(),
    val releaseFavorites: List<PortableReleaseFavoriteDto> = emptyList(),
    val releaseRatings: List<PortableReleaseRatingDto> = emptyList(),
    val artistDislikes: List<PortableArtistDislikeDto> = emptyList(),
    val releaseDislikes: List<PortableReleaseDislikeDto> = emptyList(),
    val trackPins: List<PortableTrackPinDto> = emptyList(),
    val artistPins: List<PortableArtistPinDto> = emptyList(),
    val releasePins: List<PortableReleasePinDto> = emptyList(),
    val playlists: List<JsonElement> = emptyList(),
)

// ---------------------------------------------------------------------------
// Playlists
// ---------------------------------------------------------------------------

@Serializable
data class PlaylistCreateDto(
    val title: String,
    val kind: String = "static",
    val visibility: String = "private",
    val description: String? = null,
)

@Serializable
data class PlaylistImportEntryDto(val trackId: String)

/**
 * Idempotent playlist create/append/replace request.
 *
 * `mode=create` creates a private static playlist and its first entry in one
 * request; `mode=append` needs the current revision so a stale client cannot
 * silently overwrite a change made elsewhere.
 */
@Serializable
data class PlaylistImportRequestDto(
    val mode: String,
    val idempotencyKey: String,
    val playlistId: String? = null,
    val revision: Long? = null,
    val playlist: PlaylistCreateDto? = null,
    val entries: List<PlaylistImportEntryDto> = emptyList(),
)

@Serializable
data class PlaylistImportResultDto(
    val playlistId: String = "",
    @Serializable(with = FlexibleLongSerializer::class) val revision: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val entriesWritten: Long = 0,
    val replayed: Boolean = false,
)

@Serializable
data class PlaylistEntryCreateDto(
    @Serializable(with = FlexibleLongSerializer::class) val revision: Long,
    val trackId: String,
)

@Serializable
data class PlaylistAddedEntryDto(
    @Serializable(with = FlexibleLongSerializer::class) val revision: Long = 0,
    val entryId: String = "",
)

@Serializable
data class ConcertDto(
    val artistId: String? = null,
    val date: String? = null,
    val venue: String? = null,
    val city: String? = null,
)

@Serializable
data class PlaylistDto(
    val id: String = "",
    val ownerId: String = "",
    val title: String = "",
    val description: String? = null,
    val kind: String = "static",
    val visibility: String = "private",
    val mqlQuery: String? = null,
    val concert: ConcertDto? = null,
    @Serializable(with = FlexibleLongSerializer::class) val revision: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val entryCount: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val updatedAtMillis: Long = 0,
    val owned: Boolean = false,
    val artworkUrl: String? = null,
    /** Additive list summary fields for dynamic playlists. */
    @Serializable(with = FlexibleIntSerializer::class) val resultCount: Int? = null,
    val hasMoreMatches: Boolean? = null,
)

@Serializable
data class PlaylistEntryDto(
    val id: String = "",
    val trackId: String = "",
    val title: String = "",
    @Serializable(with = FlexibleIntSerializer::class) val position: Int = 0,
    val section: String? = null,
    val note: String? = null,
    val available: Boolean = false,
    val artistId: String? = null,
    val artistName: String? = null,
    val releaseId: String? = null,
    val releaseTitle: String? = null,
    val releaseYear: Int? = null,
)

@Serializable
data class EvaluatedDto(val items: List<TrackDto> = emptyList(), val nextCursor: String? = null)

@Serializable
data class PlaylistDetailDto(
    val id: String = "",
    val ownerId: String = "",
    val title: String = "",
    val description: String? = null,
    val kind: String = "static",
    val visibility: String = "private",
    val mqlQuery: String? = null,
    val concert: ConcertDto? = null,
    @Serializable(with = FlexibleLongSerializer::class) val revision: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val entryCount: Long = 0,
    @Serializable(with = FlexibleLongSerializer::class) val updatedAtMillis: Long = 0,
    val owned: Boolean = false,
    val artworkUrl: String? = null,
    val entries: List<PlaylistEntryDto> = emptyList(),
    val evaluated: EvaluatedDto? = null,
)
