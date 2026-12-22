package org.melodee.android.catalog

import androidx.media3.common.MediaItem
import kotlinx.coroutines.CancellationException
import org.melodee.android.model.Album
import org.melodee.android.model.Artist
import org.melodee.android.model.QueueContext
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.model.Track
import org.melodee.android.model.disallows
import org.melodee.core.voice.VoiceFocus
import org.melodee.core.voice.VoiceQuery
import org.melodee.core.voice.VoiceText

/**
 * Turns a voice request into one bounded, playable queue.
 *
 * Resolution is deliberately server-filtered and best-match rather than "take the
 * first search row": a spoken request carries title and artist separately, and a
 * raw sentence is not a track title. Every lookup is a single bounded page; a
 * voice command never walks the library.
 */
class VoicePlaybackResolver(private val catalog: VoiceCatalog) {
    suspend fun resolve(query: VoiceQuery): VoicePlayback? {
        if (query.isEmpty) return null
        if (isFavoritesRequest(query)) {
            resolveFavorites(query)?.let { return it }
        }
        return when (query.focus) {
            VoiceFocus.ARTIST -> resolveArtist(query)
                ?: resolveAlbum(query)
                ?: resolveTrack(query)

            VoiceFocus.ALBUM -> resolveAlbum(query)
                ?: resolveTrack(query)

            VoiceFocus.PLAYLIST -> resolvePlaylist(query)
                ?: resolveTrack(query)

            VoiceFocus.TRACK -> resolveTrack(query)
                ?: resolveAlbum(query)

            VoiceFocus.UNKNOWN -> if (query.hasTitle) {
                resolveTrack(query) ?: resolveAlbum(query) ?: resolveArtist(query)
            } else {
                resolveArtist(query) ?: resolveAlbum(query) ?: resolveTrack(query)
            }
        }
    }

    /**
     * "Play my favorites" / "play my liked songs" starts the same randomized
     * favorites queue as Home's Favorites shuffle. The canonical favorites page is
     * used instead of the random endpoint because older servers ignore the random
     * endpoint's favorite filter; the account's dislike index is still applied.
     */
    private suspend fun resolveFavorites(query: VoiceQuery): VoicePlayback? {
        val page = attempt {
            catalog.favorites(cursor = null, limit = FAVORITES_LIMIT)
        } ?: return resolvePlaylist(query)
        val favorites = page.items
        if (favorites.isEmpty()) return resolvePlaylist(query)
        val index = attempt { catalog.listenerIndex() }
        val eligible = favorites
            .distinctBy(Track::id)
            .filterNot { index?.disallows(it) == true }
            .shuffled()
        if (eligible.isEmpty()) return resolvePlaylist(query)
        val items = attempt { catalog.mediaItemsFor(eligible) }.orEmpty()
        if (items.isEmpty()) return resolvePlaylist(query)
        val next = page.nextCursor?.takeIf { it.isNotBlank() }
        return VoicePlayback(
            items = items,
            startIndex = 0,
            context = QueueContext.RADIO,
            contextId = FAVORITES_CONTEXT_ID,
            // Voice has no capability snapshot here; the canonical favorites cursor
            // is the one continuation that works on every supported server.
            mix = next?.let {
                ShuffleMixState(
                    source = ShuffleSource.FAVORITES,
                    minRating = 4,
                    mode = ShuffleMixMode.FAVORITES_CURSOR,
                    nextCursor = it,
                )
            },
        )
    }

    private fun isFavoritesRequest(query: VoiceQuery): Boolean {
        if (query.focus == VoiceFocus.ARTIST) return false
        // "Favorites" can be a real song or album title. Only treat it as the
        // account's favorites when no artist/album slot narrows it to content.
        if (query.artist != null || query.album != null) return false
        val candidates = listOfNotNull(
            query.playlist,
            query.title,
            query.album,
            query.rawQuery,
        )
        return candidates.any { VoiceText.normalize(it) in FAVORITES_PHRASES }
    }

    private suspend fun resolveTrack(query: VoiceQuery): VoicePlayback? {
        val requestedTitle = query.title ?: query.rawQuery
        val terms = VoiceText.searchTerms(requestedTitle)
        if (terms.isEmpty()) return null

        val artist = query.artist
        if (artist != null) {
            // The server applies the credited-artist substring before LIMIT, which
            // is what makes "Rosalinda's Eyes" plus "Billy Joel" a bounded lookup.
            for (term in terms) {
                val candidates = attempt {
                    catalog.searchTracks(
                        title = term,
                        artist = artist,
                        release = query.album,
                        limit = TRACK_LOOKUP_LIMIT,
                    )
                }.orEmpty()
                bestByTitle(candidates, requestedTitle)?.let { return queueForTrack(it) }
            }
        }

        for (term in terms) {
            val candidates = attempt {
                catalog.searchTracks(
                    title = term,
                    release = query.album,
                    limit = TRACK_LOOKUP_LIMIT,
                )
            }.orEmpty()
            val ranked = rankByTitle(candidates, requestedTitle)
            if (ranked.isEmpty()) continue

            if (artist == null) return queueForTrack(ranked.first())

            // No server artist match: enrich only the few plausible title matches,
            // then reject a same-title track by another artist.
            for (candidate in ranked.take(MAX_CONTEXT_CANDIDATES)) {
                val enriched = attempt { catalog.resolveTrackContext(candidate) }
                    ?: candidate
                if (VoiceText.artistScore(enriched.artist, artist) > 0) {
                    return queueForTrack(enriched)
                }
            }
        }
        return null
    }

    private suspend fun resolveAlbum(query: VoiceQuery): VoicePlayback? {
        val requestedTitle = query.album ?: query.title ?: query.rawQuery
        val terms = VoiceText.searchTerms(requestedTitle)
        if (terms.isEmpty()) return null

        for (term in terms) {
            val albums = attempt { catalog.searchDomain(term, "releases", ALBUM_LOOKUP_LIMIT) }
                ?.albums
                .orEmpty()
            val ranked = rankAlbums(albums, requestedTitle, query.artist)
            if (ranked.isNotEmpty()) {
                val album = ranked.first()
                val tracks = attempt { catalog.albumTracks(album.id) }.orEmpty()
                if (tracks.isNotEmpty()) {
                    return VoicePlayback(
                        items = catalog.mediaItemsFor(tracks),
                        startIndex = 0,
                        context = QueueContext.ALBUM,
                        contextId = album.id,
                    )
                }
            }
        }

        // A server may know the release under a name the grouped search did not
        // return. The track filter can still prove the release exists.
        val albumFilter = query.album
        if (albumFilter != null) {
            for (term in VoiceText.searchTerms(query.title ?: albumFilter)) {
                val tracks = attempt {
                    catalog.searchTracks(
                        title = term,
                        release = albumFilter,
                        limit = TRACK_LOOKUP_LIMIT,
                    )
                }.orEmpty()
                rankByTitle(tracks, query.title ?: albumFilter).firstOrNull()?.let {
                    return queueForTrack(it)
                }
            }
        }
        return null
    }

    private suspend fun resolveArtist(query: VoiceQuery): VoicePlayback? {
        val requestedArtist = query.artist ?: query.rawQuery
        val terms = VoiceText.searchTerms(requestedArtist)
        if (terms.isEmpty()) return null

        for (term in terms) {
            val artists = attempt { catalog.searchDomain(term, "artists", ARTIST_LOOKUP_LIMIT) }
                ?.artists
                .orEmpty()
            val best = rankArtists(artists, requestedArtist).firstOrNull() ?: continue
            val releases = attempt {
                catalog.artistReleases(best.id, cursor = null, limit = ARTIST_RELEASE_LIMIT)
            }?.items.orEmpty()
            for (release in releases.take(MAX_ARTIST_RELEASES)) {
                val tracks = attempt { catalog.albumTracks(release.id) }.orEmpty()
                if (tracks.isNotEmpty()) {
                    return VoicePlayback(
                        items = catalog.mediaItemsFor(tracks),
                        startIndex = 0,
                        context = QueueContext.ARTIST,
                        contextId = best.id,
                    )
                }
            }
        }
        return null
    }

    /**
     * Playlists have no server-side search in the current native contract. This
     * one bounded first page is an explicit best-effort scan, not a library walk.
     */
    private suspend fun resolvePlaylist(query: VoiceQuery): VoicePlayback? {
        val requested = query.playlist ?: query.rawQuery
        val terms = VoiceText.searchTerms(requested)
        if (terms.isEmpty()) return null
        val page = attempt { catalog.playlists(cursor = null, limit = MusicCatalog.MAX_LIMIT) }
            ?.items.orEmpty()
        val ranked = page
            .map { playlist -> playlist to VoiceText.titleScore(playlist.title, requested) }
            .filter { (_, score) -> score > 0 }
            .sortedWith(
                compareByDescending<Pair<org.melodee.android.model.Playlist, Int>> { it.second }
                    .thenBy { VoiceText.normalize(it.first.title) }
                    .thenBy { it.first.id },
            )
            .map { it.first }
        val best = ranked.firstOrNull() ?: return null
        val tracks = attempt { catalog.playlistTracks(best.id) }.orEmpty()
        if (tracks.isEmpty()) return null
        return VoicePlayback(
            items = catalog.mediaItemsFor(tracks),
            startIndex = 0,
            context = QueueContext.PLAYLIST,
            contextId = best.id,
        )
    }

    private suspend fun queueForTrack(track: Track): VoicePlayback? {
        val enriched = attempt { catalog.resolveTrackContext(track) } ?: track
        val albumId = enriched.albumId.takeIf { it.isNotBlank() }
        val queueTracks = if (albumId != null) {
            val albumTrackIds = attempt {
                catalog.expandSelection(LiveMusicCatalog.ALBUM_PREFIX + albumId)
            }.orEmpty()
            if (albumTrackIds.isNotEmpty()) {
                attempt { catalog.mediaItems(albumTrackIds) }.orEmpty()
            } else {
                catalog.mediaItemsFor(listOf(enriched))
            }
        } else {
            catalog.mediaItemsFor(listOf(enriched))
        }
        if (queueTracks.isEmpty()) return null
        val index = queueTracks.indexOfFirst { LiveMediaItems.trackFrom(it)?.id == enriched.id }
            .takeIf { it >= 0 } ?: 0
        return VoicePlayback(
            items = queueTracks,
            startIndex = index,
            context = if (albumId != null) QueueContext.ALBUM else QueueContext.MANUAL,
            contextId = albumId,
        )
    }

    private fun bestByTitle(candidates: List<Track>, requestedTitle: String): Track? =
        rankByTitle(candidates, requestedTitle).firstOrNull()

    private fun rankByTitle(candidates: List<Track>, requestedTitle: String): List<Track> =
        candidates
            .map { track -> track to VoiceText.titleScore(track.title, requestedTitle) }
            .filter { (_, score) -> score > 0 }
            .sortedWith(
                compareByDescending<Pair<Track, Int>> { it.second }
                    .thenBy { VoiceText.normalize(it.first.title) }
                    .thenBy { it.first.id },
            )
            .map { it.first }

    private fun rankAlbums(albums: List<Album>, requestedTitle: String, artist: String?): List<Album> =
        albums
            .map { album ->
                val title = VoiceText.titleScore(album.title, requestedTitle)
                val performer = VoiceText.artistScore(album.artist, artist)
                Triple(album, title, performer)
            }
            .filter { (_, title, performer) ->
                title > 0 && (artist == null || performer > 0)
            }
            .sortedWith(
                compareByDescending<Triple<Album, Int, Int>> { it.second }
                    .thenByDescending { it.third }
                    .thenBy { VoiceText.normalize(it.first.title) }
                    .thenBy { it.first.id },
            )
            .map { it.first }

    private fun rankArtists(artists: List<Artist>, requested: String): List<Artist> =
        artists
            .map { artist -> artist to VoiceText.titleScore(artist.name, requested) }
            .filter { (_, score) -> score > 0 }
            .sortedWith(
                compareByDescending<Pair<Artist, Int>> { it.second }
                    .thenBy { VoiceText.normalize(it.first.name) }
                    .thenBy { it.first.id },
            )
            .map { it.first }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TRACK_LOOKUP_LIMIT = 50
        const val ALBUM_LOOKUP_LIMIT = 25
        const val ARTIST_LOOKUP_LIMIT = 25
        const val ARTIST_RELEASE_LIMIT = 25
        const val MAX_ARTIST_RELEASES = 3
        const val FAVORITES_LIMIT = 100
        const val FAVORITES_CONTEXT_ID = "favorites"

        val FAVORITES_PHRASES = setOf(
            "favorites",
            "favourites",
            "my favorites",
            "my favourites",
            "favorite songs",
            "favourite songs",
            "my favorite songs",
            "my favourite songs",
            "liked songs",
            "my liked songs",
            "liked music",
            "my liked music",
            "songs i like",
            "songs i liked",
        )
        const val MAX_CONTEXT_CANDIDATES = 5
    }
}

data class VoicePlayback(
    val items: List<MediaItem>,
    val startIndex: Int,
    val context: QueueContext,
    val contextId: String?,
    val mix: ShuffleMixState? = null,
)
