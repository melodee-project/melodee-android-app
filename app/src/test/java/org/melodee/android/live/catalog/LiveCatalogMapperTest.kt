package org.melodee.android.live.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.melodee.android.live.api.ArtistRelationshipDto
import org.melodee.android.live.api.ArtistDto
import org.melodee.android.live.api.ListenerStateDto
import org.melodee.android.live.api.MembershipDto
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.api.ReleaseDetailDto
import org.melodee.android.live.api.ReleaseDto
import org.melodee.android.live.api.TrackCreditDto
import org.melodee.android.live.api.TrackDetailDto
import org.melodee.android.live.api.TrackDto
import org.melodee.android.live.api.TrackMembershipDto
import org.melodee.android.live.api.TrackRefDto
import org.melodee.android.model.Artwork
import org.melodee.android.model.Track

class LiveCatalogMapperTest {
    private val origin = OriginPolicy.normalize("https://music.example.test", false).getOrThrow()

    @Test fun `a summary refresh keeps metadata learned from detail`() {
        val artwork = Artwork.Local(1)
        val detailed = Track(
            id = "track-1",
            title = "Solar Wind",
            artist = "Aurora",
            albumId = "release-1",
            albumTitle = "Northern Lights",
            durationMs = 198_000,
            trackNumber = 2,
            discNumber = 1,
            artwork = artwork,
            artistId = "artist-1",
            assetId = "asset-1",
            assetDigest = "digest-1",
            assetFormat = "flac",
            editorialRevision = 7,
            favorite = true,
            rating = 4,
            disliked = true,
            pinned = true,
        )

        val refreshed = TrackDto(
            id = "track-1",
            title = "Solar Wind",
            durationMs = 0,
            favorite = false,
        ).toTrack(origin, fallback = detailed)

        assertEquals("Aurora", refreshed.artist)
        assertEquals("artist-1", refreshed.artistId)
        assertEquals("release-1", refreshed.albumId)
        assertEquals("Northern Lights", refreshed.albumTitle)
        assertEquals(198_000, refreshed.durationMs)
        assertEquals(2, refreshed.trackNumber)
        assertEquals(1, refreshed.discNumber)
        assertSame(artwork, refreshed.artwork)
        assertEquals("asset-1", refreshed.assetId)
        assertEquals(7, refreshed.editorialRevision)
        assertEquals(4, refreshed.rating)
        assertTrue(refreshed.disliked)
        assertTrue(refreshed.pinned)
        // A list response is authoritative for the summary fields it actually owns.
        assertEquals(false, refreshed.favorite)
    }

    @Test fun `a bare summary does not invent artist or release`() {
        val summary = TrackDto(
            id = "track-1",
            title = "Solar Wind",
            durationMs = 198_000,
            favorite = false,
        ).toTrack(origin)

        assertEquals("", summary.artist)
        assertEquals("", summary.albumTitle)
        assertEquals("", summary.albumId)
    }

    @Test fun `track detail prefers a primary artist over alphabetically earlier credits`() {
        val detail = TrackDetailDto(
            id = "track-1",
            title = "Solar Wind",
            durationMs = 198_000,
            credits = listOf(
                TrackCreditDto(
                    artistId = "composer-1",
                    artistName = "A Composer",
                    role = "composer",
                    position = 1,
                ),
                TrackCreditDto(
                    artistId = "artist-1",
                    artistName = "Aurora",
                    role = "primary_artist",
                    position = 1,
                ),
            ),
            memberships = listOf(
                TrackMembershipDto(
                    id = "membership-addition",
                    releaseId = "release-addition",
                    releaseTitle = "Compilation",
                    releaseKind = "real",
                    discNumber = 1,
                    position = 9,
                    isAddition = true,
                ),
                TrackMembershipDto(
                    id = "membership-main",
                    releaseId = "release-1",
                    releaseTitle = "Northern Lights",
                    releaseKind = "real",
                    discNumber = 1,
                    position = 2,
                    isAddition = false,
                ),
            ),
            listenerState = ListenerStateDto(favorite = true, rating = 3),
        )

        val track = detail.toTrack(origin)

        assertEquals("Aurora", track.artist)
        assertEquals("artist-1", track.artistId)
        assertEquals("Northern Lights", track.albumTitle)
        assertEquals("release-1", track.albumId)
        assertEquals(2, track.trackNumber)
        assertTrue(track.favorite)
        assertEquals(3, track.rating)
    }

    @Test fun `track detail keeps every primary artist but suppresses support roles`() {
        val detail = TrackDetailDto(
            id = "track-1",
            title = "Solar Wind",
            credits = listOf(
                TrackCreditDto(artistId = "producer-1", artistName = "Producer", role = "producer", position = 1),
                TrackCreditDto(artistId = "artist-1", artistName = "Aurora", role = "primary_artist", position = 1),
                TrackCreditDto(artistId = "artist-2", artistName = "Borealis", role = "primary_artist", position = 2),
            ),
        )

        assertEquals("Aurora, Borealis", detail.toTrack(origin).artist)
    }

    @Test fun `track detail falls back to featured then any named credit`() {
        val featured = TrackDetailDto(
            id = "track-1",
            title = "Solar Wind",
            credits = listOf(
                TrackCreditDto(artistId = "artist-2", artistName = "Borealis", role = "featured_artist", position = 1),
            ),
        )
        assertEquals("Borealis", featured.toTrack(origin).artist)

        val other = TrackDetailDto(
            id = "track-1",
            title = "Solar Wind",
            credits = listOf(
                TrackCreditDto(artistId = "artist-3", artistName = "ensemble", role = "ensemble", position = 1),
            ),
        )
        assertEquals("ensemble", other.toTrack(origin).artist)
    }

    @Test fun `artist relationship mapping keeps the navigable target and readable label`() {
        val relationship = ArtistRelationshipDto(
            id = "relationship-1",
            relationshipType = "member_of",
            relatedArtistId = "artist-2",
            relatedArtistName = "Borealis",
            relatedArtistRetired = true,
            ended = true,
            startYear = 2001,
            endYear = 2010,
        ).toArtistRelationship()

        assertEquals("relationship-1", relationship.id)
        assertEquals("artist-2", relationship.relatedArtistId)
        assertEquals("Borealis", relationship.relatedArtistName)
        assertEquals("member of", relationship.label)
        assertTrue(relationship.relatedArtistRetired)
        assertTrue(relationship.ended)
        assertEquals(2001, relationship.startYear)
        assertEquals(2010, relationship.endYear)
    }

    @Test fun `server summary context fills artist release year and release cover`() {
        val summary = TrackDto(
            id = "track-1",
            title = "Solar Wind",
            durationMs = 198_000,
            favorite = true,
            artistId = "artist-1",
            artistName = "Aurora",
            releaseId = "release-1",
            releaseTitle = "Northern Lights",
            releaseYear = 2024,
        ).toTrack(origin)

        assertEquals("Aurora", summary.artist)
        assertEquals("artist-1", summary.artistId)
        assertEquals("Northern Lights", summary.albumTitle)
        assertEquals(2024, summary.releaseYear)
        assertTrue((summary.artwork as Artwork.Remote).url.endsWith("/api/v1/artworks/release/release-1"))
    }

    @Test fun `release detail maps server count runtime and primary artwork state`() {
        val album = ReleaseDetailDto(
            id = "release-1",
            title = "Northern Lights",
            mainArtist = ArtistDto(id = "artist-1", name = "Aurora"),
            trackCount = 12,
            runtimeMs = 4_500_000,
            runtimeKnownTrackCount = 10,
            hasPrimaryArtwork = false,
        ).toAlbum(origin)

        assertEquals(12, album.trackCount)
        assertEquals(4_500_000L, album.runtimeMs)
        assertEquals(10, album.runtimeKnownTrackCount)
        assertEquals(false, album.hasPrimaryArtwork)
        assertEquals(Artwork.Local(org.melodee.android.R.drawable.art_placeholder), album.artwork)
    }

    @Test fun `release summary without primary artwork uses the local placeholder`() {
        val album = ReleaseDto(
            id = "release-1",
            title = "Northern Lights",
            mainArtist = ArtistDto(id = "artist-1", name = "Aurora"),
            hasPrimaryArtwork = false,
        ).toAlbum(origin)

        assertEquals(false, album.hasPrimaryArtwork)
        assertEquals(Artwork.Local(org.melodee.android.R.drawable.art_placeholder), album.artwork)
    }

    @Test fun `release detail rows with no primary artwork use the local placeholder`() {
        val detail = ReleaseDetailDto(
            id = "release-1",
            title = "Northern Lights",
            mainArtist = ArtistDto(id = "artist-1", name = "Aurora"),
            hasPrimaryArtwork = false,
            tracks = listOf(
                MembershipDto(
                    id = "membership-1",
                    position = 1,
                    track = TrackRefDto("track-1", "Solar Wind"),
                ),
            ),
        )

        val track = detail.toTracks(origin).single()

        assertEquals(Artwork.Local(org.melodee.android.R.drawable.art_placeholder), track.artwork)
    }

    @Test fun `track detail membership supplies release year and release cover`() {
        val detail = TrackDetailDto(
            id = "track-1",
            title = "Solar Wind",
            credits = listOf(
                TrackCreditDto(artistId = "artist-1", artistName = "Aurora", role = "primary_artist", position = 1),
            ),
            memberships = listOf(
                TrackMembershipDto(
                    id = "membership-1",
                    releaseId = "release-1",
                    releaseTitle = "Northern Lights",
                    releaseYear = 2024,
                    position = 1,
                ),
            ),
        ).toTrack(origin)

        assertEquals("Northern Lights", detail.albumTitle)
        assertEquals(2024, detail.releaseYear)
        assertTrue((detail.artwork as Artwork.Remote).url.endsWith("/api/v1/artworks/release/release-1"))
    }
}
