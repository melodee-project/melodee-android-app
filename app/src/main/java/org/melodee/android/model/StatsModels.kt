package org.melodee.android.model

/** Instance-wide catalog totals and qualified play count. */
data class CatalogStats(
    val plays: Long,
    val artists: Long,
    val releases: Long,
    val tracks: Long,
    val totalDurationMs: Long,
)

data class ListeningTotals(
    val plays: Long,
    val playedMillis: Long,
    val distinctTracks: Long,
    val distinctArtists: Long,
    val distinctReleases: Long,
)

/** One row of a listening chart. */
data class ChartEntry(
    val id: String,
    val title: String,
    val plays: Long,
    val playedMillis: Long,
)

/** Account-scoped listening report for one bounded time window. */
data class ListeningStats(
    val fromMillis: Long,
    val toMillis: Long,
    val timezone: String,
    val totals: ListeningTotals,
    val topTracks: List<ChartEntry> = emptyList(),
    val topArtists: List<ChartEntry> = emptyList(),
    val topReleases: List<ChartEntry> = emptyList(),
)

/** Counts derived from the account's portable listener state. */
data class UserStateSummary(
    val likedTracks: Int = 0,
    val likedArtists: Int = 0,
    val likedReleases: Int = 0,
    val dislikedTracks: Int = 0,
    val dislikedArtists: Int = 0,
    val dislikedReleases: Int = 0,
    val ratedTracks: Int = 0,
    val ratedArtists: Int = 0,
    val ratedReleases: Int = 0,
    val pinnedTracks: Int = 0,
    val pinnedArtists: Int = 0,
    val pinnedReleases: Int = 0,
    val playlists: Int = 0,
) {
    val liked: Int get() = likedTracks + likedArtists + likedReleases
    val disliked: Int get() = dislikedTracks + dislikedArtists + dislikedReleases
    val rated: Int get() = ratedTracks + ratedArtists + ratedReleases
    val pinned: Int get() = pinnedTracks + pinnedArtists + pinnedReleases
}

/**
 * A deliberately partial snapshot: one server endpoint may be unavailable on an older
 * deployment without hiding the other two sections.
 */
data class StatsSnapshot(
    val catalog: CatalogStats? = null,
    val listening: ListeningStats? = null,
    val userState: UserStateSummary? = null,
    val catalogUnavailable: Boolean = false,
    val listeningUnavailable: Boolean = false,
    val userStateUnavailable: Boolean = false,
    val fetchedAtMillis: Long = 0,
) {
    val hasAny: Boolean get() = catalog != null || listening != null || userState != null
}
