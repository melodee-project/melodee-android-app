package org.melodee.android.live.catalog

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.melodee.android.live.api.ArtistChartRowDto
import org.melodee.android.live.api.CatalogStatsDto
import org.melodee.android.live.api.ListeningStatsDto
import org.melodee.android.live.api.ListeningTotalsDto
import org.melodee.android.live.api.ReleaseChartRowDto
import org.melodee.android.live.api.TrackChartRowDto
import org.melodee.android.live.api.UserStateDocumentDto
import org.melodee.android.live.api.UserStateExportDto

class StatsMapperTest {
    @Test fun `catalog stats map every server total`() {
        val stats = CatalogStatsDto(
            plays = 42,
            artists = 135,
            releases = 78,
            tracks = 732,
            totalDurationMs = 189_460_463,
        ).toCatalogStats()

        assertEquals(42, stats.plays)
        assertEquals(135, stats.artists)
        assertEquals(78, stats.releases)
        assertEquals(732, stats.tracks)
        assertEquals(189_460_463, stats.totalDurationMs)
    }

    @Test fun `listening stats map totals and every chart`() {
        val stats = ListeningStatsDto(
            fromMillis = 1_000,
            toMillis = 2_000,
            timezone = "America/Chicago",
            totals = ListeningTotalsDto(
                plays = 12,
                playedMillis = 3_600_000,
                distinctTracks = 8,
                distinctArtists = 4,
                distinctReleases = 3,
            ),
            topTracks = listOf(
                TrackChartRowDto(trackId = "track-1", title = "Song", plays = 5, playedMillis = 100),
            ),
            topArtists = listOf(
                ArtistChartRowDto(artistId = "artist-1", name = "Artist", plays = 6, playedMillis = 200),
            ),
            topReleases = listOf(
                ReleaseChartRowDto(releaseId = "release-1", title = "Album", plays = 7, playedMillis = 300),
            ),
        ).toListeningStats()

        assertEquals("America/Chicago", stats.timezone)
        assertEquals(12, stats.totals.plays)
        assertEquals(4, stats.totals.distinctArtists)
        assertEquals("track-1", stats.topTracks.single().id)
        assertEquals("Song", stats.topTracks.single().title)
        assertEquals("artist-1", stats.topArtists.single().id)
        assertEquals("Artist", stats.topArtists.single().title)
        assertEquals("release-1", stats.topReleases.single().id)
        assertEquals(7, stats.topReleases.single().plays)
    }

    @Test fun `user state export counts every listener state category`() {
        fun values(count: Int) = List(count) { JsonPrimitive(it) }
        val export = UserStateExportDto(
            document = UserStateDocumentDto(
                favorites = values(2),
                ratings = values(3),
                dislikes = values(1),
                artistFavorites = values(4),
                artistRatings = values(5),
                releaseFavorites = values(6),
                releaseRatings = values(7),
                artistDislikes = values(8),
                releaseDislikes = values(9),
                trackPins = values(10),
                artistPins = values(11),
                releasePins = values(12),
                playlists = values(13),
            ),
        )

        val summary = export.toUserStateSummary()

        assertEquals(2, summary.likedTracks)
        assertEquals(4, summary.likedArtists)
        assertEquals(6, summary.likedReleases)
        assertEquals(12, summary.liked)
        assertEquals(1, summary.dislikedTracks)
        assertEquals(8, summary.dislikedArtists)
        assertEquals(9, summary.dislikedReleases)
        assertEquals(18, summary.disliked)
        assertEquals(3, summary.ratedTracks)
        assertEquals(5, summary.ratedArtists)
        assertEquals(7, summary.ratedReleases)
        assertEquals(15, summary.rated)
        assertEquals(10, summary.pinnedTracks)
        assertEquals(11, summary.pinnedArtists)
        assertEquals(12, summary.pinnedReleases)
        assertEquals(33, summary.pinned)
        assertEquals(13, summary.playlists)
    }
}
