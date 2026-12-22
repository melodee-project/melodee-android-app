package org.melodee.android.catalog

import androidx.media3.common.MediaItem
import org.melodee.android.model.Album
import org.melodee.android.model.ListenerIndex
import org.melodee.android.model.Page
import org.melodee.android.model.Playlist
import org.melodee.android.model.SearchResults
import org.melodee.android.model.Track

/**
 * The narrow catalog surface a voice request needs.
 *
 * Keeping it separate from [MusicCatalog] lets the resolver be tested without a
 * network or a fake implementation of every browse/mutation method. The live
 * catalog is the only production implementation.
 */
interface VoiceCatalog {
    /**
     * Track browse with the server-side filters voice requests need.
     *
     * The native `/tracks` endpoint filters by title, credited artist and release
     * name. Voice intents carry those as separate slots, so searching the raw
     * sentence as a title would miss "Rosalinda's Eyes by Billy Joel".
     */
    suspend fun searchTracks(
        title: String? = null,
        artist: String? = null,
        release: String? = null,
        limit: Int = MusicCatalog.DEFAULT_LIMIT,
    ): List<Track>

    suspend fun searchDomain(
        query: String,
        type: String = "all",
        limit: Int = MusicCatalog.DEFAULT_LIMIT,
        cursor: String? = null,
    ): SearchResults

    suspend fun albumTracks(id: String): List<Track>

    suspend fun artistReleases(
        id: String,
        cursor: String? = null,
        limit: Int = MusicCatalog.DEFAULT_LIMIT,
    ): Page<Album>

    suspend fun playlists(
        cursor: String? = null,
        limit: Int = MusicCatalog.DEFAULT_LIMIT,
        includeDynamicCounts: Boolean = false,
    ): Page<Playlist>

    suspend fun playlistTracks(id: String): List<Track>

    /** The account's favorited Tracks, used by "play my favorites". */
    suspend fun favorites(
        cursor: String? = null,
        limit: Int = MusicCatalog.DEFAULT_LIMIT,
    ): Page<Track>

    /** Account-scoped dislike state, so voice favorites never include a disliked Track. */
    suspend fun listenerIndex(): ListenerIndex

    suspend fun resolveTrackContext(track: Track): Track

    suspend fun expandSelection(mediaId: String): List<String>?

    suspend fun mediaItems(trackIds: List<String>): List<MediaItem>

    suspend fun mediaItemsFor(tracks: List<Track>): List<MediaItem>
}
