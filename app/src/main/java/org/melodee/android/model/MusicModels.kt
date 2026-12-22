package org.melodee.android.model

sealed interface Artwork {
    data class Local(val drawableRes: Int) : Artwork
    data class Remote(val url: String) : Artwork
}

/**
 * One canonical Melodee Track.
 *
 * User-facing copy still says "song"; the identity is the server's canonical Track
 * public id, which survives release membership and asset changes.
 *
 * [assetId]/[assetDigest] are populated when the server reported a preferred asset
 * for this track. A blank asset id means "stream the server's current preferred
 * asset"; the transport validator (`ETag`) then guards cached ranges.
 */
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val albumId: String,
    val albumTitle: String,
    /** Original release year, or 0 when the server did not provide one. */
    val releaseYear: Int = 0,
    val durationMs: Long,
    val trackNumber: Int = 0,
    val discNumber: Int = 0,
    val artwork: Artwork,
    val artistId: String = "",
    val assetId: String = "",
    val assetDigest: String = "",
    val assetFormat: String = "",
    /** Editorial revision reported by the server; display/refresh only. */
    val editorialRevision: Long = 0,
    val favorite: Boolean = false,
    val rating: Int = 0,
    val disliked: Boolean = false,
    val pinned: Boolean = false,
) {
    init {
        require(id.isNotBlank() && title.isNotBlank())
        require(rating in 0..5)
        require(durationMs >= 0)
    }

    val playable: Boolean get() = title.isNotBlank()
}

/** A server Release, presented as an album. */
data class Album(
    val id: String,
    val title: String,
    val artist: String,
    val artistId: String,
    val originalYear: Int,
    val kind: String,
    val classification: String,
    val artwork: Artwork,
    val trackCount: Int,
    val trackIds: List<String> = emptyList(),
    val revision: Long = 0,
    val favorite: Boolean = false,
    val rating: Int = 0,
    val disliked: Boolean = false,
    val pinned: Boolean = false,
    /** Complete Release detail runtime; null when the server cannot report it. */
    val runtimeMs: Long? = null,
    /** How many Tracks contributed to [runtimeMs]; used to mark a partial runtime. */
    val runtimeKnownTrackCount: Int = 0,
    /** Null means the connected server predates the primary-artwork flag. */
    val hasPrimaryArtwork: Boolean? = null,
)

data class Artist(
    val id: String,
    val name: String,
    val artwork: Artwork,
    val releaseCount: Int,
    val trackCreditCount: Int,
    val favorite: Boolean = false,
    val rating: Int = 0,
    val disliked: Boolean = false,
    val pinned: Boolean = false,
)

/**
 * One verified factual connection between two artists.
 *
 * [relatedArtistId] is the artist to navigate to; [label] is the server's
 * human-readable relationship name and falls back to a readable form of
 * [relationshipType] when a deployment omits it.
 */
data class ArtistRelationship(
    val id: String,
    val relationshipType: String,
    val label: String,
    val relatedArtistId: String,
    val relatedArtistName: String,
    val relatedArtistRetired: Boolean = false,
    val ended: Boolean = false,
    val startYear: Int? = null,
    val endYear: Int? = null,
)

data class Playlist(
    val id: String,
    val title: String,
    val description: String?,
    val artwork: Artwork,
    val entryCount: Int,
    val kind: String,
    val visibility: String,
    val owned: Boolean,
    val revision: Long,
    val trackIds: List<String> = emptyList(),
)

/** One occurrence in a playlist. Entry identity is independent of Track identity. */
data class PlaylistEntry(
    val id: String,
    val trackId: String,
    val title: String,
    val position: Int,
    val section: String?,
    val available: Boolean,
    /** Additive display context when the server provides it. */
    val artistId: String = "",
    val artistName: String = "",
    val releaseId: String = "",
    val releaseTitle: String = "",
    val releaseYear: Int = 0,
)

data class SearchResults(
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val nextTrackCursor: String? = null,
    val nextAlbumCursor: String? = null,
    val nextArtistCursor: String? = null,
    /** Complete server match totals; null on servers that predate this field. */
    val counts: SearchCounts? = null,
)

/**
 * Complete search match totals regardless of the current result page. A null
 * component means the server did not publish that total, never a zero result.
 */
data class SearchCounts(
    val tracks: Long? = null,
    val albums: Long? = null,
    val artists: Long? = null,
)

data class HomeFeed(
    val recentAlbums: List<Album> = emptyList(),
    val recentTracks: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
)

/**
 * One bounded playlist evaluation.
 *
 * Dynamic playlists are evaluated server-side; `hasMore` means another evaluation
 * cursor exists, so the loaded count must be shown as `N+`, never as a total.
 */
data class PlaylistTracksPage(
    val tracks: List<Track>,
    val hasMore: Boolean = false,
)

/**
 * A bounded evaluated result count for one dynamic playlist revision.
 *
 * Dynamic playlists have no stored entries; this count comes from a short-lived
 * server evaluation. [hasMoreMatches] means more tracks match the saved query than
 * the server's result policy returned, so the count must be presented as `N+`.
 */
data class PlaylistCount(
    val revision: Long,
    val count: Int,
    val hasMoreMatches: Boolean = false,
)

/** One cursor page. `nextCursor == null` means the server reported completion. */
data class Page<T>(val items: List<T>, val nextCursor: String?) {
    companion object {
        fun <T> empty(): Page<T> = Page(emptyList(), null)
    }
}

/** A queue entry is distinct from a track because the same track can appear twice. */
data class QueueEntry(
    val entryId: String,
    val track: Track,
)

enum class QueueContext { ALBUM, PLAYLIST, ARTIST, RADIO, MANUAL }

data class PlaybackSnapshot(
    val entries: List<QueueEntry>,
    val currentIndex: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeatMode: Int,
    val shuffleOrder: List<Int>,
    val context: QueueContext = QueueContext.MANUAL,
    val contextId: String? = null,
    val updatedAtMillis: Long = 0,
)


/** Server-authoritative listener state for one Track. */
data class ListenerState(
    val favorite: Boolean = false,
    val rating: Int = 0,
    val disliked: Boolean = false,
    val pinned: Boolean = false,
)

/**
 * One account-scoped snapshot of the portable listener facts the UI needs.
 *
 * This is the single source for row badges, shuffle eligibility, the Pinned album
 * section and the "From Your Library" fallback. It never stores credentials and is
 * discarded when the account changes.
 */
data class ListenerIndex(
    val favoriteTracks: Set<String> = emptySet(),
    val dislikedTracks: Set<String> = emptySet(),
    val favoriteReleases: Set<String> = emptySet(),
    val dislikedReleases: Set<String> = emptySet(),
    val favoriteArtists: Set<String> = emptySet(),
    val dislikedArtists: Set<String> = emptySet(),
    val pinnedReleases: Set<String> = emptySet(),
    val trackRatings: Map<String, Int> = emptyMap(),
    /** Track -> representative release, used for the fallback release ranking. */
    val trackReleaseIds: Map<String, String> = emptyMap(),
) {
    fun trackFavorite(id: String): Boolean = id in favoriteTracks
    fun trackDisliked(id: String): Boolean = id in dislikedTracks
    fun releaseFavorite(id: String): Boolean = id in favoriteReleases
    fun releaseDisliked(id: String): Boolean = id in dislikedReleases
    fun artistFavorite(id: String): Boolean = id in favoriteArtists
    fun artistDisliked(id: String): Boolean = id in dislikedArtists

    /** Favorite or rated tracks per release, highest first with deterministic ties. */
    fun releaseActivityCounts(): Map<String, Int> {
        val active = favoriteTracks + trackRatings.keys
        return active.mapNotNull { trackReleaseIds[it] }
            .filter { it.isNotBlank() }
            .groupingBy { it }
            .eachCount()
    }
}
