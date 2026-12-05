package org.melodee.android.catalog

import androidx.media3.common.MediaItem
import org.melodee.android.model.Album
import org.melodee.android.model.Artist
import org.melodee.android.model.HomeFeed
import org.melodee.android.model.Page
import org.melodee.android.model.Playlist
import org.melodee.android.model.SearchResults
import org.melodee.android.model.Track

/**
 * The single live catalog boundary used by the playback service, Android Auto and
 * the phone UI.
 *
 * Every list is a server cursor page; there is no eager full-catalog download and
 * no client-computed total. Implementations expose stable public ids and the Media3
 * metadata contract only.
 */
interface MusicCatalog {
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
    suspend fun mediaItems(trackIds: List<String>): List<MediaItem>

    /** Build MediaItems for already-known tracks (no extra request). */
    suspend fun mediaItemsFor(tracks: List<Track>): List<MediaItem>

    /** Raw track ids for a browsable selection, or null if the id is a single track. */
    suspend fun expandSelection(mediaId: String): List<String>?

    suspend fun home(): HomeFeed

    suspend fun albums(cursor: String? = null, limit: Int = DEFAULT_LIMIT): Page<Album>
    suspend fun album(id: String): Album?
    suspend fun albumTracks(id: String): List<Track>

    suspend fun artists(cursor: String? = null, limit: Int = DEFAULT_LIMIT): Page<Artist>
    suspend fun artist(id: String): Artist?
    suspend fun artistReleases(id: String, cursor: String? = null, limit: Int = DEFAULT_LIMIT): Page<Album>

    suspend fun playlists(cursor: String? = null, limit: Int = DEFAULT_LIMIT): Page<Playlist>
    suspend fun playlist(id: String): Playlist?
    suspend fun playlistTracks(id: String): List<Track>

    suspend fun tracks(cursor: String? = null, limit: Int = DEFAULT_LIMIT, query: String? = null): Page<Track>
    suspend fun favorites(cursor: String? = null, limit: Int = DEFAULT_LIMIT): Page<Track>

    /** Grouped cursor search; `type` is `all`, `artists`, `releases` or `tracks`. */
    suspend fun searchDomain(
        query: String,
        type: String = "all",
        limit: Int = DEFAULT_LIMIT,
        cursor: String? = null,
    ): SearchResults

    /** Idempotent Track favourite mutation for the authenticated account. */
    suspend fun setFavorite(trackId: String, favorite: Boolean)

    /** Sets a 1-5 rating, or clears it when [rating] is 0. */
    suspend fun setTrackRating(trackId: String, rating: Int)

    /** Clears cached browse/cursor state. Called on logout and account change. */
    fun clearCaches()

    companion object {
        const val DEFAULT_LIMIT = 25
        const val MAX_LIMIT = 100
    }
}
