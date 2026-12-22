package org.melodee.android.catalog

import androidx.media3.common.MediaItem
import org.melodee.android.model.Album
import org.melodee.android.model.Artist
import org.melodee.android.model.ArtistRelationship
import org.melodee.android.model.HomeFeed
import org.melodee.android.model.Page
import org.melodee.android.model.Playlist
import org.melodee.android.model.SearchResults
import org.melodee.android.model.StatsSnapshot
import org.melodee.android.model.Track
import org.melodee.android.model.ListenerState

/**
 * The single live catalog boundary used by the playback service, Android Auto and
 * the phone UI.
 *
 * Every list is a server cursor page; there is no eager full-catalog download and
 * no client-computed total. Implementations expose stable public ids and the Media3
 * metadata contract only.
 */
interface MusicCatalog : VoiceCatalog {
    /** Synchronous metadata reconstruction for controller-owned queue/player items. */
    fun trackFromMediaItem(item: MediaItem): Track?

    suspend fun root(): MediaItem
    suspend fun item(mediaId: String): MediaItem?

    /** Android Auto page bridge over the server's opaque cursors. */
    suspend fun children(mediaId: String, page: Int, pageSize: Int): List<MediaItem>
    suspend fun search(query: String, page: Int, pageSize: Int): List<MediaItem>

    /** Bounded count of results the first page actually contains; never a catalog total. */
    suspend fun searchCount(query: String): Int

    /** Build fresh MediaItems for raw track ids. Never persists transport URLs. */
    override suspend fun mediaItems(trackIds: List<String>): List<MediaItem>

    /** Build MediaItems for already-known tracks (no extra request). */
    override suspend fun mediaItemsFor(tracks: List<Track>): List<MediaItem>

    /**
     * Fill artist/release/year/cover context for a summary track.
     *
     * Newer servers return all of it in the list payload; this fallback is used
     * only when a field is missing, is deduplicated by the callers, and never
     * fabricates a value.
     */
    override suspend fun resolveTrackContext(track: Track): Track

    /** Raw track ids for a browsable selection, or null if the id is a single track. */
    override suspend fun expandSelection(mediaId: String): List<String>?

    /**
     * Expand one controller-owned [item] to its playable context.
     *
     * A row selected in Android Auto already carries its album id in metadata, so
     * this avoids a track-detail request that can race session restoration.
     */
    suspend fun expandSelectionFor(item: MediaItem): List<String>?

    suspend fun home(): HomeFeed

    suspend fun albums(
        cursor: String? = null,
        limit: Int = DEFAULT_LIMIT,
        sort: String? = null,
        direction: String? = null,
    ): Page<Album>
    suspend fun album(id: String): Album?
    override suspend fun albumTracks(id: String): List<Track>

    suspend fun artists(
        cursor: String? = null,
        limit: Int = DEFAULT_LIMIT,
        sort: String? = null,
        direction: String? = null,
    ): Page<Artist>
    suspend fun artist(id: String): Artist?
    override suspend fun artistReleases(id: String, cursor: String?, limit: Int): Page<Album>

    /** Verified factual relationships for an artist; empty on pre-1.6.0 servers. */
    suspend fun artistRelationships(artistId: String): List<ArtistRelationship>

    override suspend fun playlists(
        cursor: String?,
        limit: Int,
        includeDynamicCounts: Boolean,
    ): Page<Playlist>
    suspend fun playlist(id: String): Playlist?

    /** Append one track occurrence; returns the playlist's new revision. */
    suspend fun addPlaylistEntry(playlistId: String, revision: Long, trackId: String): Long

    /** Create a private static playlist containing [trackId]; returns its public id. */
    suspend fun createPlaylistWithTrack(title: String, trackId: String): String
    override suspend fun playlistTracks(id: String): List<Track>

    /**
     * One bounded evaluation page. Static playlists return their stored entries
     * with `hasMore = false`; dynamic playlists preserve the evaluation cursor flag.
     */
    suspend fun playlistTracksPage(
        id: String,
        limit: Int = MAX_LIMIT,
    ): org.melodee.android.model.PlaylistTracksPage =
        org.melodee.android.model.PlaylistTracksPage(playlistTracks(id), false)

    suspend fun tracks(cursor: String? = null, limit: Int = DEFAULT_LIMIT, query: String? = null): Page<Track>

    /** One-shot server-random eligible tracks for a shuffle mix. */
    suspend fun randomTracks(
        limit: Int = DEFAULT_LIMIT,
        favoriteOnly: Boolean = false,
        minRating: Int = 0,
        ratingSource: String = "mine",
        minCommunityRatingCount: Int = 1,
        excludeDisliked: Boolean = true,
        excludeDislikedReleases: Boolean = true,
        excludeDislikedArtists: Boolean = true,
    ): List<Track>

    /**
     * One stable server-seeded page for a Shuffle Mix. The playback service uses
     * this after the first page to continue a mix without changing its source.
     */
    suspend fun shuffleMixPage(
        mix: org.melodee.android.model.ShuffleMix,
        seed: String,
        cursor: String? = null,
        limit: Int = MAX_LIMIT,
    ): Page<Track>

    /** Read-only MQL query for a rated/favorite mix when the server supports it. */
    suspend fun mqlTracks(query: String, limit: Int = MAX_LIMIT): List<Track>

    override suspend fun favorites(cursor: String?, limit: Int): Page<Track>
    suspend fun favoriteArtists(cursor: String? = null, limit: Int = DEFAULT_LIMIT): Page<Artist>
    suspend fun favoriteReleases(cursor: String? = null, limit: Int = DEFAULT_LIMIT): Page<Album>

    /** Grouped cursor search; `type` is `all`, `artists`, `releases` or `tracks`. */
    override suspend fun searchDomain(
        query: String,
        type: String,
        limit: Int,
        cursor: String?,
    ): SearchResults

    /**
     * Catalog, listening and portable user-state counters for the stats panel.
     *
     * Each section is independently nullable so a server that predates the catalog
     * totals endpoint still renders listening and library counts.
     */
    suspend fun stats(): StatsSnapshot

    /** Account-scoped portable favorite/dislike/rating/pin facts for UI badges and mixes. */
    override suspend fun listenerIndex(): org.melodee.android.model.ListenerIndex

    /** The signed-in account's custom avatar, or null when the server has none. */
    suspend fun accountAvatar(): org.melodee.android.model.Artwork?

    /** Server-authoritative favourite/rating state for one Track. */
    suspend fun listenerState(trackId: String): ListenerState

    /** Idempotent Track favourite mutation for the authenticated account. */
    suspend fun setFavorite(trackId: String, favorite: Boolean)

    /** Idempotent Artist favourite mutation. */
    suspend fun setArtistFavorite(artistId: String, favorite: Boolean)

    /** Idempotent Release favourite mutation. */
    suspend fun setReleaseFavorite(releaseId: String, favorite: Boolean)

    /** Idempotent Artist dislike mutation. */
    suspend fun setArtistDislike(artistId: String, disliked: Boolean)

    /** Idempotent Release dislike mutation. */
    suspend fun setReleaseDislike(releaseId: String, disliked: Boolean)

    /** Idempotent Track dislike mutation. */
    suspend fun setTrackDislike(trackId: String, disliked: Boolean)

    /** Idempotent Artist pin mutation. */
    suspend fun setArtistPin(artistId: String, pinned: Boolean)

    /** Idempotent Release pin mutation. */
    suspend fun setReleasePin(releaseId: String, pinned: Boolean)

    /** Idempotent Track pin mutation. */
    suspend fun setTrackPin(trackId: String, pinned: Boolean)

    /** Sets a 1-5 rating, or clears it when [rating] is 0. */
    suspend fun setTrackRating(trackId: String, rating: Int)

    /** Sets a 1-5 Artist rating, or clears it when [rating] is 0. */
    suspend fun setArtistRating(artistId: String, rating: Int)

    /** Sets a 1-5 Release rating, or clears it when [rating] is 0. */
    suspend fun setReleaseRating(releaseId: String, rating: Int)

    /** Clears cached browse/cursor state. Called on logout and account change. */
    fun clearCaches()

    companion object {
        const val DEFAULT_LIMIT = 25
        const val MAX_LIMIT = 100
    }
}
