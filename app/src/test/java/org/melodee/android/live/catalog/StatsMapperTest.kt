package org.melodee.android.live.catalog

import org.junit.Assert.assertEquals
import org.junit.Test
import org.melodee.android.live.api.ArtistChartRowDto
import org.melodee.android.live.api.CatalogStatsDto
import org.melodee.android.live.api.ListeningStatsDto
import org.melodee.android.live.api.ListeningTotalsDto
import org.melodee.android.live.api.PortableArtistDislikeDto
import org.melodee.android.live.api.PortableArtistFavoriteDto
import org.melodee.android.live.api.PortableArtistPinDto
import org.melodee.android.live.api.PortableArtistRatingDto
import org.melodee.android.live.api.PortableDislikeDto
import org.melodee.android.live.api.PortableFavoriteDto
import org.melodee.android.live.api.PortableRatingDto
import org.melodee.android.live.api.PortableReleaseDislikeDto
import org.melodee.android.live.api.PortableReleaseFavoriteDto
import org.melodee.android.live.api.PortableReleasePinDto
import org.melodee.android.live.api.PortableReleaseRatingDto
import org.melodee.android.live.api.PortableTrackPinDto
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
        fun <T> values(count: Int, create: () -> T) = List(count) { create() }
        val export = UserStateExportDto(
            document = UserStateDocumentDto(
                favorites = values(2) { PortableFavoriteDto() },
                ratings = values(3) { PortableRatingDto() },
                dislikes = values(1) { PortableDislikeDto() },
                artistFavorites = values(4) { PortableArtistFavoriteDto() },
                artistRatings = values(5) { PortableArtistRatingDto() },
                releaseFavorites = values(6) { PortableReleaseFavoriteDto() },
                releaseRatings = values(7) { PortableReleaseRatingDto() },
                artistDislikes = values(8) { PortableArtistDislikeDto() },
                releaseDislikes = values(9) { PortableReleaseDislikeDto() },
                trackPins = values(10) { PortableTrackPinDto() },
                artistPins = values(11) { PortableArtistPinDto() },
                releasePins = values(12) { PortableReleasePinDto() },
                playlists = values(13) { kotlinx.serialization.json.JsonPrimitive("p") },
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
