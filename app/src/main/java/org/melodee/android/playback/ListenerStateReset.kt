package org.melodee.android.playback

/**
 * Drop every local listener-state override. A reload or account change must not
 * let a stale row/dialog preference outrank the newly fetched server state.
 */
internal fun LibraryUiState.withClearedTrackOverrides(): LibraryUiState = copy(
    trackFavoriteOverrides = emptyMap(),
    trackDislikeOverrides = emptyMap(),
)
