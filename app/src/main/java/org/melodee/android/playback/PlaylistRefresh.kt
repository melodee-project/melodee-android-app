package org.melodee.android.playback

import org.melodee.android.model.Playlist
import org.melodee.android.model.Track
import org.melodee.android.model.isDynamicPlaylist
import org.melodee.core.paging.CursorPageState

/** Home mirrors the first page at the same size its initial feed requests. */
internal const val HOME_PLAYLIST_LIMIT = 8

/**
 * Monotonic token for targeted playlist refreshes.
 *
 * A full library reload and every `refreshPlaylists()` call take a new token, so a
 * result from an older request can never overwrite newer playlist state.
 */
internal class PlaylistRefreshGeneration {
    var current: Long = 0L
        private set

    fun next(): Long {
        current += 1
        return current
    }

    fun isCurrent(token: Long): Boolean = token == current
}

/**
 * Show the existing playlist rows while a targeted refresh is in flight.
 *
 * The previous page and cursor are deliberately retained: on failure the listener
 * keeps usable content and can still load more, while [CursorPageState.error]
 * reports the refresh problem.
 */
internal fun LibraryUiState.playlistRefreshStarted(generation: Long): LibraryUiState = copy(
    playlists = playlists.copy(
        loading = true,
        loadingMore = false,
        error = null,
        generation = generation,
    ),
)

/**
 * Apply one successful targeted playlist refresh.
 *
 * Both Library → Playlists and Home → Your playlists are updated from the same
 * first page. Returns null for a superseded generation so a stale response cannot
 * overwrite a newer refresh.
 */
internal fun LibraryUiState.withRefreshedPlaylists(
    generation: Long,
    activeGeneration: Long,
    items: List<Playlist>,
    nextCursor: String?,
    endReached: Boolean,
): LibraryUiState? {
    if (generation != activeGeneration) return null
    return copy(
        playlists = CursorPageState(
            items = items,
            nextCursor = nextCursor,
            loading = false,
            endReached = endReached,
            generation = generation,
        ),
        home = home.copy(playlists = items.take(HOME_PLAYLIST_LIMIT)),
    )
}

/**
 * Apply a count-free Home-strip refresh without touching the count-bearing Library
 * chain. Home requests no dynamic counts and therefore must not erase the rows
 * the Playlists tab is displaying.
 */
internal fun LibraryUiState.withRefreshedHomePlaylists(items: List<Playlist>): LibraryUiState =
    copy(home = home.copy(playlists = items.take(HOME_PLAYLIST_LIMIT)))

/**
 * The already-visible evaluation to use when the listener immediately starts the
 * open playlist. Returning null means no matching loaded detail exists (or the
 * evaluation was empty) and the caller must read the server.
 */
internal fun LibraryUiState.playlistTracksForPlayback(id: String): List<Track>? =
    selectedPlaylistTracks.takeIf { selectedPlaylist?.id == id && it.isNotEmpty() }

/** Drop a list-level count that was fetched before the listener state changed. */
internal fun Playlist.withoutDynamicCount(): Playlist =
    if (isDynamicPlaylist() && (resultCount != null || hasMoreMatches)) {
        copy(resultCount = null, hasMoreMatches = false)
    } else {
        this
    }

/**
 * Clear count-bearing dynamic rows after a listener-state change. The next
 * Playlists refresh reloads them from the server; until then the honest
 * nonnumeric label is safer than a number known to be stale.
 */
internal fun LibraryUiState.invalidateDynamicPlaylistCounts(): LibraryUiState = copy(
    playlists = playlists.copy(items = playlists.items.map(Playlist::withoutDynamicCount)),
    home = home.copy(playlists = home.playlists.map(Playlist::withoutDynamicCount)),
    selectedPlaylist = selectedPlaylist?.withoutDynamicCount(),
)

/**
 * Mark a failed targeted refresh without discarding the last good playlist page or
 * any other part of the library. Returns null for a superseded generation.
 */
internal fun LibraryUiState.withPlaylistRefreshFailure(
    generation: Long,
    activeGeneration: Long,
    message: String,
): LibraryUiState? {
    if (generation != activeGeneration) return null
    return copy(
        playlists = playlists.copy(
            loading = false,
            loadingMore = false,
            error = message,
        ),
    )
}
