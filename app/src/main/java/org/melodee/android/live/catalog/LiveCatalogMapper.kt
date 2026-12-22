package org.melodee.android.live.catalog

import org.melodee.android.R
import org.melodee.android.live.api.ArtistDetailDto
import org.melodee.android.live.api.ArtistDto
import org.melodee.android.live.api.ArtistRelationshipDto
import org.melodee.android.live.api.ListDto
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.api.MembershipDto
import org.melodee.android.live.api.PlaylistDetailDto
import org.melodee.android.live.api.PlaylistDto
import org.melodee.android.live.api.ReleaseDetailDto
import org.melodee.android.live.api.ReleaseDto
import org.melodee.android.live.api.ServerOrigin
import org.melodee.android.live.api.TrackCreditDto
import org.melodee.android.live.api.TrackDetailDto
import org.melodee.android.live.api.TrackDto
import org.melodee.android.live.api.TrackMembershipDto
import org.melodee.android.live.cache.StreamIdentity
import org.melodee.android.model.Album
import org.melodee.android.model.Artwork
import org.melodee.android.model.Artist
import org.melodee.android.model.ArtistRelationship
import org.melodee.android.model.ListenerIndex
import org.melodee.android.model.Page
import org.melodee.android.model.Playlist
import org.melodee.android.model.PlaylistEntry
import org.melodee.android.model.Track
import org.melodee.core.auth.AccountScope

internal const val ARTWORK_OWNER_RELEASE = "release"
internal const val ARTWORK_OWNER_ARTIST = "artist"
internal const val ARTWORK_OWNER_TRACK = "track"
internal const val ARTWORK_OWNER_PLAYLIST = "playlist"

/**
 * Artwork is addressed by owner, not by a URL the client invents.
 *
 * `GET /api/v1/artworks/{owner_kind}/{owner_id}` is public for catalog artwork,
 * serves the owner's current revision at the server's supported 500 px variant,
 * returns a placeholder when the owner exists without artwork, and carries a strong
 * `ETag` plus `Cache-Control: public, max-age=300`.
 */
internal fun ownerArtwork(origin: ServerOrigin, ownerKind: String, ownerId: String): Artwork.Remote? {
    if (ownerId.isBlank()) return null
    return runCatching {
        Artwork.Remote(origin.api("api/v1/artworks/$ownerKind/${ownerId.encodedSegment()}").toString())
    }.getOrNull()
}

/** Path-segment encoding for a public id; ids are UUID/ULID shaped and stay readable. */
internal fun String.encodedSegment(): String =
    java.net.URLEncoder.encode(this, "UTF-8").replace("+", "%20")

internal fun artworkOrPlaceholder(artwork: Artwork.Remote?): Artwork =
    artwork ?: Artwork.Local(R.drawable.art_placeholder)

internal fun <T, R> ListDto<T>.mapPage(transform: (T) -> R): Page<R> =
    Page(items.map(transform), nextCursor)

internal fun ArtistDto.toArtist(origin: ServerOrigin): Artist = Artist(
    id = id,
    name = name.ifBlank { "Unknown artist" },
    artwork = artworkOrPlaceholder(ownerArtwork(origin, ARTWORK_OWNER_ARTIST, id)),
    releaseCount = 0,
    trackCreditCount = 0,
)

internal fun ArtistDetailDto.toArtist(origin: ServerOrigin): Artist = Artist(
    id = id,
    name = name.ifBlank { "Unknown artist" },
    artwork = artworkOrPlaceholder(ownerArtwork(origin, ARTWORK_OWNER_ARTIST, id)),
    releaseCount = releaseCount.toInt(),
    trackCreditCount = trackCreditCount.toInt(),
    favorite = listenerState?.favorite ?: false,
    rating = listenerState?.rating ?: 0,
    disliked = listenerState?.disliked ?: false,
    pinned = listenerState?.pinned ?: false,
)

internal fun ArtistRelationshipDto.toArtistRelationship(): ArtistRelationship = ArtistRelationship(
    id = id,
    relationshipType = relationshipType,
    label = label.ifBlank {
        relationshipType.replace('_', ' ').trim().ifBlank { "Related artist" }
    },
    relatedArtistId = relatedArtistId,
    relatedArtistName = relatedArtistName.ifBlank { "Unknown artist" },
    relatedArtistRetired = relatedArtistRetired,
    ended = ended,
    startYear = startYear?.takeIf { it > 0 },
    endYear = endYear?.takeIf { it > 0 },
)

internal fun ReleaseDto.toAlbum(origin: ServerOrigin, trackIds: List<String> = emptyList()): Album = Album(
    id = id,
    title = title.ifBlank { "Unknown album" },
    artist = mainArtist.name.ifBlank { "Unknown artist" },
    artistId = mainArtist.id,
    originalYear = originalYear,
    kind = kind,
    classification = classification,
    artwork = releaseArtwork(origin, id, hasPrimaryArtwork),
    trackCount = trackIds.size,
    trackIds = trackIds,
    revision = revision,
    hasPrimaryArtwork = hasPrimaryArtwork,
)

internal fun ReleaseDetailDto.toAlbum(origin: ServerOrigin): Album = Album(
    id = id,
    title = title.ifBlank { "Unknown album" },
    artist = mainArtist.name.ifBlank { "Unknown artist" },
    artistId = mainArtist.id,
    originalYear = originalYear,
    kind = kind,
    classification = classification,
    artwork = releaseArtwork(origin, id, hasPrimaryArtwork),
    trackCount = trackCount.takeIf { it > 0L }?.toInt() ?: tracks.size,
    trackIds = tracks.map { it.track.id },
    revision = revision,
    favorite = listenerState?.favorite ?: false,
    rating = listenerState?.rating ?: 0,
    disliked = listenerState?.disliked ?: false,
    pinned = listenerState?.pinned ?: false,
    runtimeMs = runtimeMs,
    runtimeKnownTrackCount = runtimeKnownTrackCount.toInt(),
    hasPrimaryArtwork = hasPrimaryArtwork,
)

/**
 * The 1.15.0 summary flag lets the client skip an owner-artwork request when the
 * server says the Release has no primary image. A null flag is an older server and
 * keeps the existing owner-artwork request with its server placeholder fallback.
 */
private fun releaseArtwork(
    origin: ServerOrigin,
    releaseId: String,
    hasPrimaryArtwork: Boolean?,
): Artwork =
    if (hasPrimaryArtwork == false) {
        Artwork.Local(R.drawable.art_placeholder)
    } else {
        artworkOrPlaceholder(ownerArtwork(origin, ARTWORK_OWNER_RELEASE, releaseId))
    }

/**
 * Album membership order is the server's disc/position order; it is preserved
 * exactly and never re-sorted locally.
 */
internal fun ReleaseDetailDto.toTracks(origin: ServerOrigin): List<Track> = tracks.map { it.toTrack(origin, this) }

internal fun MembershipDto.toTrack(origin: ServerOrigin, release: ReleaseDetailDto): Track {
    val resolvedTitle = displayTitle?.takeIf { it.isNotBlank() } ?: track.title
    return Track(
        id = track.id,
        title = resolvedTitle.ifBlank { "Unknown song" },
        artist = release.mainArtist.name.ifBlank { "Unknown artist" },
        artistId = release.mainArtist.id,
        albumId = release.id,
        albumTitle = release.title.ifBlank { "Unknown album" },
        releaseYear = release.originalYear,
        durationMs = 0,
        trackNumber = position,
        discNumber = discNumber,
        artwork = if (release.hasPrimaryArtwork == false) {
            Artwork.Local(R.drawable.art_placeholder)
        } else {
            artworkOrPlaceholder(ownerArtwork(origin, ARTWORK_OWNER_RELEASE, release.id))
        },
    )
}

/**
 * A bare Track summary from a list response: identity, title, duration, favourite.
 *
 * The server summary deliberately omits artist/release context. [fallback] lets a
 * summary refresh carry forward metadata already learned from a detail response
 * instead of replacing it with blanks.
 */
internal fun TrackDto.toTrack(origin: ServerOrigin, fallback: Track? = null): Track = Track(
    id = id,
    title = title.ifBlank { fallback?.title ?: "Unknown song" },
    artist = artistName?.takeIf { it.isNotBlank() } ?: fallback?.artist.orEmpty(),
    artistId = artistId?.takeIf { it.isNotBlank() } ?: fallback?.artistId.orEmpty(),
    albumId = releaseId?.takeIf { it.isNotBlank() } ?: fallback?.albumId.orEmpty(),
    albumTitle = releaseTitle?.takeIf { it.isNotBlank() } ?: fallback?.albumTitle.orEmpty(),
    releaseYear = releaseYear ?: fallback?.releaseYear ?: 0,
    durationMs = durationMs.coerceAtLeast(fallback?.durationMs ?: 0),
    trackNumber = fallback?.trackNumber ?: 0,
    discNumber = fallback?.discNumber ?: 0,
    artwork = releaseId?.takeIf { it.isNotBlank() }
        ?.let { ownerArtwork(origin, ARTWORK_OWNER_RELEASE, it) }
        ?: fallback?.artwork
        ?: artworkOrPlaceholder(ownerArtwork(origin, ARTWORK_OWNER_TRACK, id)),
    assetId = fallback?.assetId.orEmpty(),
    assetDigest = fallback?.assetDigest.orEmpty(),
    assetFormat = fallback?.assetFormat.orEmpty(),
    editorialRevision = fallback?.editorialRevision ?: 0,
    favorite = favorite,
    rating = fallback?.rating ?: 0,
    disliked = fallback?.disliked ?: false,
    pinned = fallback?.pinned ?: false,
)

/**
 * Track detail enriches a summary with credits, memberships, genre, duration and the
 * preferred immutable asset.
 *
 * Credits are returned in role order, so the first entry is not necessarily the
 * performing artist. Prefer a primary-artist credit, then a featured credit, and only
 * then the first named credit. Memberships are likewise ordered by internal release id;
 * prefer a non-addition membership when one exists.
 */
internal fun TrackDetailDto.toTrack(origin: ServerOrigin, fallback: Track? = null): Track {
    val credits = displayCredits()
    val credit = credits.firstOrNull()
    val membership = displayMembership()
    return Track(
        id = id,
        title = title.ifBlank { fallback?.title ?: "Unknown song" },
        artist = credits.map { it.artistName.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(", ")
            .ifEmpty { fallback?.artist.orEmpty() },
        artistId = credit?.artistId ?: fallback?.artistId.orEmpty(),
        albumId = membership?.releaseId ?: fallback?.albumId.orEmpty(),
        albumTitle = membership?.releaseTitle?.takeIf { it.isNotBlank() }
            ?: fallback?.albumTitle.orEmpty(),
        releaseYear = membership?.releaseYear ?: fallback?.releaseYear ?: 0,
        durationMs = durationMs.coerceAtLeast(fallback?.durationMs ?: 0),
        trackNumber = membership?.position ?: fallback?.trackNumber ?: 0,
        discNumber = membership?.discNumber ?: fallback?.discNumber ?: 0,
        artwork = membership?.releaseId?.takeIf { it.isNotBlank() }
            ?.let { ownerArtwork(origin, ARTWORK_OWNER_RELEASE, it) }
            ?: fallback?.artwork
            ?: artworkOrPlaceholder(ownerArtwork(origin, ARTWORK_OWNER_TRACK, id)),
        editorialRevision = revision,
        assetId = preferredAsset?.id.orEmpty(),
        assetDigest = preferredAsset?.digest.orEmpty(),
        assetFormat = preferredAsset?.format.orEmpty(),
        favorite = listenerState?.favorite ?: favorite,
        rating = listenerState?.rating ?: fallback?.rating ?: 0,
        disliked = listenerState?.disliked ?: fallback?.disliked ?: false,
        pinned = listenerState?.pinned ?: fallback?.pinned ?: false,
    )
}

/** Performing credits in the order a listener should read them. */
internal fun TrackDetailDto.displayCredits(): List<TrackCreditDto> {
    fun named(role: String) = credits.filter { it.role == role && it.artistName.isNotBlank() }
    return named("primary_artist").ifEmpty { named("featured_artist") }
        .ifEmpty { credits.filter { it.artistName.isNotBlank() }.take(1) }
}

/** A release membership suitable for display; additions are least representative. */
internal fun TrackDetailDto.displayMembership(): TrackMembershipDto? =
    memberships.firstOrNull { !it.isAddition && it.releaseTitle.isNotBlank() }
        ?: memberships.firstOrNull { it.releaseTitle.isNotBlank() }
        ?: memberships.firstOrNull()

internal fun PlaylistDto.toPlaylist(origin: ServerOrigin, trackIds: List<String> = emptyList()): Playlist = Playlist(
    id = id,
    title = title.ifBlank { "Untitled playlist" },
    description = description,
    artwork = artworkOrPlaceholder(
        artworkUrl?.let { sameOriginArtwork(origin, it) }
            ?: ownerArtwork(origin, ARTWORK_OWNER_PLAYLIST, id),
    ),
    entryCount = entryCount.toInt(),
    kind = kind,
    visibility = visibility,
    owned = owned,
    revision = revision,
    trackIds = trackIds,
    resultCount = resultCount,
    hasMoreMatches = hasMoreMatches == true,
)

internal fun PlaylistDetailDto.toPlaylist(origin: ServerOrigin): Playlist = Playlist(
    id = id,
    title = title.ifBlank { "Untitled playlist" },
    description = description,
    artwork = artworkOrPlaceholder(
        artworkUrl?.let { sameOriginArtwork(origin, it) }
            ?: ownerArtwork(origin, ARTWORK_OWNER_PLAYLIST, id),
    ),
    entryCount = entryCount.toInt(),
    kind = kind,
    visibility = visibility,
    owned = owned,
    revision = revision,
    trackIds = entries.map { it.trackId } + (evaluated?.items?.map { it.id } ?: emptyList()),
)

/**
 * Map the portable listener-state document into the one account-scoped index the
 * UI uses for badges, shuffle eligibility, pinned releases and the Home highlight.
 */
internal fun org.melodee.android.live.api.UserStateDocumentDto.toListenerIndex(): ListenerIndex {
    fun org.melodee.android.live.api.PortableTrackRefDto.trackIdOrNull(): String? =
        trackId?.takeIf { it.isNotBlank() }

    val favoriteTrackIds = favorites.mapNotNull { it.track.trackIdOrNull() }.toSet()
    val trackRatings = ratings.mapNotNull { item ->
        item.track.trackIdOrNull()?.let { it to item.rating.coerceIn(1, 5) }
    }.toMap()
    val dislikedTrackIds = dislikes.mapNotNull { it.track.trackIdOrNull() }.toSet()
    val trackReleaseIds = buildMap {
        fun remember(track: org.melodee.android.live.api.PortableTrackRefDto) {
            val id = track.trackIdOrNull() ?: return
            track.releaseId?.takeIf { it.isNotBlank() }?.let { put(id, it) }
        }
        this@toListenerIndex.favorites.forEach { remember(it.track) }
        this@toListenerIndex.ratings.forEach { remember(it.track) }
    }
    return ListenerIndex(
        favoriteTracks = favoriteTrackIds,
        dislikedTracks = dislikedTrackIds,
        favoriteReleases = releaseFavorites
            .mapNotNull { it.release.releaseId?.takeIf(String::isNotBlank) }.toSet(),
        dislikedReleases = releaseDislikes
            .mapNotNull { it.release.releaseId?.takeIf(String::isNotBlank) }.toSet(),
        favoriteArtists = artistFavorites
            .mapNotNull { it.artist.artistId?.takeIf(String::isNotBlank) }.toSet(),
        dislikedArtists = artistDislikes
            .mapNotNull { it.artist.artistId?.takeIf(String::isNotBlank) }.toSet(),
        pinnedReleases = releasePins
            .mapNotNull { it.release.releaseId?.takeIf(String::isNotBlank) }.toSet(),
        trackRatings = trackRatings,
        trackReleaseIds = trackReleaseIds,
    )
}

internal fun PlaylistDetailDto.toEntries(): List<PlaylistEntry> = entries.map {
    PlaylistEntry(
        id = it.id,
        trackId = it.trackId,
        title = it.title,
        position = it.position,
        section = it.section,
        available = it.available,
        artistId = it.artistId.orEmpty(),
        artistName = it.artistName.orEmpty(),
        releaseId = it.releaseId.orEmpty(),
        releaseTitle = it.releaseTitle.orEmpty(),
        releaseYear = it.releaseYear ?: 0,
    )
}

private fun sameOriginArtwork(origin: ServerOrigin, url: String): Artwork.Remote? {
    val absolute = OriginPolicy.absoluteSameOrigin(origin, url) ?: return null
    return Artwork.Remote(absolute)
}

/**
 * The stable media identity for a track in an account.
 *
 * Blank asset information means "the server's current preferred asset"; the
 * transport still validates every resumed range with `If-Range`.
 */
internal fun streamIdentity(track: Track, account: AccountScope, serverId: String): StreamIdentity =
    StreamIdentity(
        serverId = serverId,
        accountId = account.accountId,
        trackId = track.id,
        assetId = track.assetId,
        assetDigest = track.assetDigest,
        format = track.assetFormat,
    )
