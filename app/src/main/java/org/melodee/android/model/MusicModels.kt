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
)

data class SearchResults(
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val nextTrackCursor: String? = null,
    val nextAlbumCursor: String? = null,
    val nextArtistCursor: String? = null,
)

data class HomeFeed(
    val recentAlbums: List<Album> = emptyList(),
    val recentTracks: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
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
