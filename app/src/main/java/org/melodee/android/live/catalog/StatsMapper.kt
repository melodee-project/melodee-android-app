package org.melodee.android.live.catalog

import org.melodee.android.live.api.ArtistChartRowDto
import org.melodee.android.live.api.CatalogStatsDto
import org.melodee.android.live.api.ListeningStatsDto
import org.melodee.android.live.api.ReleaseChartRowDto
import org.melodee.android.live.api.TrackChartRowDto
import org.melodee.android.live.api.UserStateExportDto
import org.melodee.android.model.CatalogStats
import org.melodee.android.model.ChartEntry
import org.melodee.android.model.ListeningStats
import org.melodee.android.model.ListeningTotals
import org.melodee.android.model.UserStateSummary

internal fun CatalogStatsDto.toCatalogStats(): CatalogStats = CatalogStats(
    plays = plays,
    artists = artists,
    releases = releases,
    tracks = tracks,
    totalDurationMs = totalDurationMs,
)

internal fun ListeningStatsDto.toListeningStats(): ListeningStats = ListeningStats(
    fromMillis = fromMillis,
    toMillis = toMillis,
    timezone = timezone,
    totals = ListeningTotals(
        plays = totals.plays,
        playedMillis = totals.playedMillis,
        distinctTracks = totals.distinctTracks,
        distinctArtists = totals.distinctArtists,
        distinctReleases = totals.distinctReleases,
    ),
    topTracks = topTracks.map { it.toChartEntry() },
    topArtists = topArtists.map { it.toChartEntry() },
    topReleases = topReleases.map { it.toChartEntry() },
)

private fun TrackChartRowDto.toChartEntry() = ChartEntry(
    id = trackId,
    title = title,
    plays = plays,
    playedMillis = playedMillis,
)

private fun ArtistChartRowDto.toChartEntry() = ChartEntry(
    id = artistId,
    title = name,
    plays = plays,
    playedMillis = playedMillis,
)

private fun ReleaseChartRowDto.toChartEntry() = ChartEntry(
    id = releaseId,
    title = title,
    plays = plays,
    playedMillis = playedMillis,
)

internal fun UserStateExportDto.toUserStateSummary(): UserStateSummary {
    val state = document
    return UserStateSummary(
        likedTracks = state.favorites.size,
        likedArtists = state.artistFavorites.size,
        likedReleases = state.releaseFavorites.size,
        dislikedTracks = state.dislikes.size,
        dislikedArtists = state.artistDislikes.size,
        dislikedReleases = state.releaseDislikes.size,
        ratedTracks = state.ratings.size,
        ratedArtists = state.artistRatings.size,
        ratedReleases = state.releaseRatings.size,
        pinnedTracks = state.trackPins.size,
        pinnedArtists = state.artistPins.size,
        pinnedReleases = state.releasePins.size,
        playlists = state.playlists.size,
    )
}
