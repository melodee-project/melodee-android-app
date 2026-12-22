package org.melodee.android.catalog

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.melodee.android.model.Album
import org.melodee.android.model.Artist
import org.melodee.android.model.Artwork
import org.melodee.android.model.ListenerIndex
import org.melodee.android.model.Page
import org.melodee.android.model.Playlist
import org.melodee.android.model.SearchResults
import org.melodee.android.model.Track
import org.melodee.core.voice.VoiceQuery

class VoicePlaybackResolverTest {
    private val rosalinda = track(
        id = "track-rosalinda",
        title = "Rosalinda's Eyes",
        artist = "Billy Joel",
        albumId = "album-52",
        albumTitle = "52nd Street",
    )
    private val bigShot = track(
        id = "track-big-shot",
        title = "Big Shot",
        artist = "Billy Joel",
        albumId = "album-52",
        albumTitle = "52nd Street",
    )
    private val halfAMile = track(
        id = "track-half",
        title = "Half a Mile Away",
        artist = "Billy Joel",
        albumId = "album-52",
        albumTitle = "52nd Street",
    )

    @Test
    fun `a spoken title without the stored apostrophe still resolves`() = runTest {
        val catalog = FakeVoiceCatalog(
            tracks = listOf(rosalinda, bigShot),
            albums = listOf(album("album-52", "52nd Street", "Billy Joel")),
            albumTracks = mapOf("album-52" to listOf(bigShot, rosalinda, halfAMile)),
        )

        val playback = VoicePlaybackResolver(catalog)
            .resolve(VoiceQuery.fromSearch("Rosalindas Eyes by Billy Joel"))
            ?: error("expected a matching track")

        assertEquals("album-52", playback.contextId)
        assertEquals(1, playback.startIndex)
        assertEquals(3, playback.items.size)
        assertEquals("live:track:track-rosalinda", playback.items[playback.startIndex].mediaId)
        assertTrue(
            "the credited-artist filter must reach the server",
            catalog.trackCalls.any { it.artist == "Billy Joel" },
        )
        assertTrue(
            "the punctuation-tolerant shortened term must be tried",
            catalog.trackCalls.any { it.title == "rosalinda" },
        )
    }

    @Test
    fun `an album request starts at the first track without a title search`() = runTest {
        val catalog = FakeVoiceCatalog(
            tracks = emptyList(),
            albums = listOf(album("album-52", "52nd Street", "Billy Joel")),
            albumTracks = mapOf("album-52" to listOf(bigShot, rosalinda)),
        )

        val playback = VoicePlaybackResolver(catalog)
            .resolve(VoiceQuery.fromSearch("52nd Street by Billy Joel"))
            ?: error("expected a matching album")

        assertEquals("album-52", playback.contextId)
        assertEquals(0, playback.startIndex)
        assertEquals(2, playback.items.size)
    }

    @Test
    fun `play my favorites starts a randomized radio queue`() = runTest {
        val catalog = FakeVoiceCatalog(
            tracks = listOf(rosalinda, bigShot, halfAMile),
            albums = emptyList(),
            albumTracks = emptyMap(),
            favorites = listOf(rosalinda, bigShot, halfAMile),
        )

        val playback = VoicePlaybackResolver(catalog)
            .resolve(VoiceQuery.fromSearch("play my favorites on Melodee"))
            ?: error("expected a favorites queue")

        assertEquals(org.melodee.android.model.QueueContext.RADIO, playback.context)
        assertEquals("favorites", playback.contextId)
        assertEquals(3, playback.items.size)
        assertEquals(
            setOf("live:track:track-rosalinda", "live:track:track-big-shot", "live:track:track-half"),
            playback.items.map { it.mediaId }.toSet(),
        )
    }

    @Test
    fun `voice favorites carry the canonical cursor continuation`() = runTest {
        val catalog = FakeVoiceCatalog(
            tracks = listOf(rosalinda),
            albums = emptyList(),
            albumTracks = emptyMap(),
            favorites = listOf(rosalinda),
            favoritesNextCursor = "page-2",
        )

        val playback = VoicePlaybackResolver(catalog)
            .resolve(VoiceQuery.fromSearch("play my favorites"))
            ?: error("expected a favorites queue")

        assertEquals(org.melodee.android.model.ShuffleMixMode.FAVORITES_CURSOR, playback.mix?.mode)
        assertEquals("page-2", playback.mix?.nextCursor)
    }

    @Test
    fun `a disliked favorite is not part of the voice favorites queue`() = runTest {
        val catalog = FakeVoiceCatalog(
            tracks = listOf(rosalinda, bigShot),
            albums = emptyList(),
            albumTracks = emptyMap(),
            favorites = listOf(rosalinda, bigShot),
            disliked = setOf("track-big-shot"),
        )

        val playback = VoicePlaybackResolver(catalog)
            .resolve(VoiceQuery.fromSearch("play my favorites"))
            ?: error("expected a favorites queue")

        assertEquals(listOf("live:track:track-rosalinda"), playback.items.map { it.mediaId })
    }

    @Test
    fun `a same-title track by another artist is never chosen`() = runTest {
        val decoy = track(
            id = "track-decoy",
            title = "Rosalinda's Eyes",
            artist = "Another Artist",
            albumId = "album-other",
            albumTitle = "Other",
        )
        val catalog = FakeVoiceCatalog(
            tracks = listOf(decoy),
            albums = emptyList(),
            albumTracks = mapOf("album-other" to listOf(decoy)),
        )

        assertNull(
            VoicePlaybackResolver(catalog)
                .resolve(VoiceQuery.fromSearch("Rosalindas Eyes by Billy Joel")),
        )
    }

    private fun album(id: String, title: String, artist: String) = Album(
        id = id,
        title = title,
        artist = artist,
        artistId = "artist-1",
        originalYear = 1978,
        kind = "real",
        classification = "studio",
        artwork = Artwork.Local(0),
        trackCount = 3,
    )

    private fun track(
        id: String,
        title: String,
        artist: String,
        albumId: String,
        albumTitle: String,
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        albumId = albumId,
        albumTitle = albumTitle,
        durationMs = 200_000,
        artwork = Artwork.Local(0),
    )

    private class FakeVoiceCatalog(
        private val tracks: List<Track>,
        private val albums: List<Album>,
        private val albumTracks: Map<String, List<Track>>,
        private val favorites: List<Track> = emptyList(),
        private val favoritesNextCursor: String? = null,
        private val disliked: Set<String> = emptySet(),
    ) : VoiceCatalog {
        val trackCalls = mutableListOf<TrackCall>()

        override suspend fun searchTracks(
            title: String?,
            artist: String?,
            release: String?,
            limit: Int,
        ): List<Track> {
            trackCalls += TrackCall(title, artist, release)
            return tracks.filter { track ->
                (title == null || track.title.contains(title, ignoreCase = true)) &&
                    (artist == null || track.artist.contains(artist, ignoreCase = true)) &&
                    (release == null || track.albumTitle.contains(release, ignoreCase = true))
            }
        }

        override suspend fun searchDomain(
            query: String,
            type: String,
            limit: Int,
            cursor: String?,
        ): SearchResults = when (type) {
            "releases" -> SearchResults(
                albums = albums.filter { it.title.contains(query, ignoreCase = true) },
            )
            "artists" -> SearchResults(
                artists = listOf(
                    Artist("artist-1", "Billy Joel", Artwork.Local(0), 1, 1),
                ).filter { it.name.contains(query, ignoreCase = true) },
            )
            else -> SearchResults()
        }

        override suspend fun albumTracks(id: String): List<Track> = albumTracks[id].orEmpty()

        override suspend fun artistReleases(
            id: String,
            cursor: String?,
            limit: Int,
        ): Page<Album> = Page(albums, null)

        override suspend fun playlists(
            cursor: String?,
            limit: Int,
            includeDynamicCounts: Boolean,
        ): Page<Playlist> =
            Page(emptyList(), null)

        override suspend fun playlistTracks(id: String): List<Track> = emptyList()

        override suspend fun favorites(cursor: String?, limit: Int): Page<Track> =
            Page(favorites, favoritesNextCursor)

        override suspend fun listenerIndex(): ListenerIndex =
            ListenerIndex(dislikedTracks = disliked)

        override suspend fun resolveTrackContext(track: Track): Track = track

        override suspend fun expandSelection(mediaId: String): List<String>? =
            if (mediaId.startsWith(LiveMusicCatalog.ALBUM_PREFIX)) {
                albumTracks[mediaId.removePrefix(LiveMusicCatalog.ALBUM_PREFIX)]
                    ?.map(Track::id)
            } else {
                null
            }

        override suspend fun mediaItems(trackIds: List<String>): List<MediaItem> {
            val all = (tracks + albumTracks.values.flatten()).associateBy(Track::id)
            return trackIds.mapNotNull { all[it]?.toItem() }
        }

        override suspend fun mediaItemsFor(tracks: List<Track>): List<MediaItem> =
            tracks.map { it.toItem() }

        private fun Track.toItem(): MediaItem = MediaItem.Builder()
            .setMediaId(LiveMusicCatalog.TRACK_PREFIX + id)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).build())
            .build()
    }

    private data class TrackCall(val title: String?, val artist: String?, val release: String?)
}
