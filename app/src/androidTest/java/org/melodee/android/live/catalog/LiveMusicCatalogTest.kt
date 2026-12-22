package org.melodee.android.live.catalog

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.catalog.LiveMusicCatalog
import org.melodee.android.data.PlaybackDatabase
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.auth.AccountMetadataStore
import org.melodee.android.live.auth.CredentialMetadata
import org.melodee.android.live.auth.LiveAccount
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.android.live.cache.StreamIdentity
import org.melodee.android.live.data.LiveQueueStore
import org.melodee.android.model.PlaybackSnapshot
import org.melodee.android.model.QueueContext
import org.melodee.android.model.QueueEntry
import org.melodee.android.model.Track
import org.melodee.android.testing.MockMelodeeServer
import org.melodee.core.auth.AccountScope
import org.melodee.core.auth.SessionStore
import org.melodee.core.auth.StoredCredential

@RunWith(AndroidJUnit4::class)
class LiveMusicCatalogTest {
    private lateinit var context: Context
    private lateinit var server: MockMelodeeServer
    private lateinit var database: PlaybackDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var session: LiveSessionManager
    private lateinit var catalog: LiveMusicCatalog
    private lateinit var queueStore: LiveQueueStore
    private lateinit var store: MemorySessionStore

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = MockMelodeeServer(InstrumentationRegistry.getInstrumentation().context)
        database = Room.inMemoryDatabaseBuilder(context, PlaybackDatabase::class.java)
            .allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
        store = MemorySessionStore()
        session = LiveSessionManager(
            api = api,
            store = store,
            accountStore = MemoryAccountStore(),
            scope = scope,
            allowInsecureLoopback = true,
            onSessionCleared = {},
        )
        catalog = LiveMusicCatalog(api, session, allowInsecureLoopback = true)
        queueStore = LiveQueueStore(database.queueSnapshotDao(), database.liveQueueDao())
    }

    @After fun tearDown() {
        scope.cancel()
        server.close()
        database.close()
    }

    private suspend fun signIn() {
        val result = session.signIn(server.url, onPrompt = {})
        assertTrue("device sign-in failed: $result", result is LiveLoginResult.Success)
    }

    @Test fun deviceSignInThenCursorCatalogAndMediaIdentity() = runBlocking {
        signIn()

        val releases = catalog.albums()
        assertEquals(1, releases.items.size)
        assertEquals("release-page-2", releases.nextCursor)
        assertEquals("Northern Lights", releases.items.first().title)

        val tracks = catalog.albumTracks("release-1")
        assertEquals(listOf("track-1", "track-2"), tracks.map(Track::id))
        // The membership display title overrides the canonical title without changing identity.
        assertEquals("Aurora (edit)", tracks[1].title)
        assertEquals("Northern Lights", tracks[0].albumTitle)

        val items = catalog.mediaItemsFor(tracks)
        assertEquals(2, items.size)
        assertTrue(items.first().mediaId.startsWith("live:track:"))
        val uri = items.first().localConfiguration!!.uri.toString()
        assertTrue(uri.startsWith("melodee://track/"))
        // Membership summaries do not carry an asset revision; the transport asks
        // for the server's current preferred asset instead of inventing one.
        assertFalse(uri.contains("asset="))
        // The server origin is part of the identity but percent-encoded; the media URI
        // itself is never an HTTP transport URL.
        assertFalse(uri.startsWith("http"))
        assertFalse(uri.contains("token", ignoreCase = true))
        assertTrue(uri.contains("sid="))

        assertEquals(listOf("track-1", "track-2"), catalog.expandSelection("live:album:release-1"))
        // Android Auto hands over one row; its media metadata carries the album id,
        // so the resulting queue must still be the whole release.
        assertEquals(listOf("track-1", "track-2"), catalog.expandSelectionFor(items[1]))
        val listenerState = catalog.listenerState("track-1")
        assertFalse(listenerState.favorite)
        assertEquals(0, listenerState.rating)
        assertNotNull(catalog.item("live:album:release-1"))
    }

    @Test fun playlistEntriesKeepDuplicateTracksInOrder() = runBlocking {
        signIn()
        val tracks = catalog.playlistTracks("playlist-1")
        assertEquals(2, tracks.size)
        // Two occurrences of the same canonical Track must not collapse.
        assertEquals(listOf("track-1", "track-1"), tracks.map(Track::id))
    }

    @Test fun favoritesAndSearchUseTheirOwnContracts() = runBlocking {
        signIn()
        val favorites = catalog.favorites()
        assertEquals(1, favorites.items.size)
        assertEquals("track-2", favorites.items.first().id)
        assertTrue(favorites.items.first().favorite)

        val results = catalog.searchDomain("Aurora", "all", 25, null)
        assertEquals(1, results.tracks.size)
        assertEquals(1, results.albums.size)
        assertEquals(1, results.artists.size)
        assertNull(results.nextTrackCursor)
    }

    @Test fun summaryCollectionsPreserveMetadataLearnedFromDetail() = runBlocking {
        signIn()
        val detailed = catalog.albumTracks("release-1")
        assertEquals("Aurora", detailed.first { it.id == "track-1" }.artist)
        assertEquals("Northern Lights", detailed.first { it.id == "track-1" }.albumTitle)

        // A song list, liked-songs page and search response all return bare Track
        // summaries. Rehydrating them must carry the known artist/release forward
        // instead of replacing detail metadata with blank strings.
        val songs = catalog.tracks().items.associateBy(Track::id)
        assertEquals("Aurora", songs.getValue("track-1").artist)
        assertEquals("Northern Lights", songs.getValue("track-1").albumTitle)

        val liked = catalog.favorites().items.single()
        assertEquals("Aurora", liked.artist)
        assertEquals("Northern Lights", liked.albumTitle)

        val searched = catalog.searchDomain("Solar", "tracks", 25, null).tracks.single()
        assertEquals("Aurora", searched.artist)
        assertEquals("Northern Lights", searched.albumTitle)
    }

    @Test fun statsSnapshotMapsCatalogListeningAndPortableState() = runBlocking {
        signIn()
        val stats = catalog.stats()
        val catalogStats = requireNotNull(stats.catalog)
        val listening = requireNotNull(stats.listening)
        val userState = requireNotNull(stats.userState)

        assertEquals(135L, catalogStats.artists)
        assertEquals(732L, catalogStats.tracks)
        assertEquals(12L, listening.totals.plays)
        assertEquals("Aurora", listening.topArtists.single().title)
        assertEquals(4, userState.liked)
        assertEquals(4, userState.pinned)
        assertEquals(2, userState.playlists)
        assertFalse(stats.catalogUnavailable)
        assertFalse(stats.listeningUnavailable)
        assertFalse(stats.userStateUnavailable)
        assertTrue(stats.fetchedAtMillis > 0)

        val paths = synchronized(server.requests) { server.requests.toList() }
        assertTrue(paths.contains("GET /api/v1/stats/catalog"))
        assertTrue(paths.contains("GET /api/v1/stats/listening"))
        assertTrue(paths.contains("GET /api/v1/user-state/export"))
    }

    @Test fun favoriteMutationIsSentAsPutAndDelete() = runBlocking {
        signIn()
        catalog.setFavorite("track-1", true)
        catalog.setFavorite("track-1", false)
        val paths = synchronized(server.requests) { server.requests.toList() }
        assertTrue(paths.contains("PUT /api/v1/tracks/track-1/favorite"))
        assertTrue(paths.contains("DELETE /api/v1/tracks/track-1/favorite"))
    }

    @Test fun artistAndReleaseListenerStateAndMutations() = runBlocking {
        signIn()
        val artist = catalog.artist("artist-1")!!
        assertEquals(4, artist.rating)
        assertFalse(artist.favorite)
        val release = catalog.album("release-1")!!
        assertEquals(3, release.rating)
        assertFalse(release.favorite)

        catalog.setArtistFavorite("artist-1", true)
        catalog.setArtistFavorite("artist-1", false)
        catalog.setArtistRating("artist-1", 5)
        catalog.setArtistRating("artist-1", 0)
        catalog.setArtistDislike("artist-1", true)
        catalog.setArtistDislike("artist-1", false)
        catalog.setArtistPin("artist-1", true)
        catalog.setArtistPin("artist-1", false)
        catalog.setReleaseFavorite("release-1", true)
        catalog.setReleaseFavorite("release-1", false)
        catalog.setReleaseRating("release-1", 2)
        catalog.setReleaseRating("release-1", 0)
        catalog.setReleaseDislike("release-1", true)
        catalog.setReleaseDislike("release-1", false)
        catalog.setReleasePin("release-1", true)
        catalog.setReleasePin("release-1", false)
        catalog.setTrackDislike("track-1", true)
        catalog.setTrackDislike("track-1", false)
        catalog.setTrackPin("track-1", true)
        catalog.setTrackPin("track-1", false)

        val favoriteArtists = catalog.favoriteArtists()
        assertEquals(listOf("artist-1"), favoriteArtists.items.map { it.id })
        assertTrue(favoriteArtists.items.single().favorite)

        val paths = synchronized(server.requests) { server.requests.toList() }
        assertTrue(paths.contains("PUT /api/v1/artists/artist-1/favorite"))
        assertTrue(paths.contains("DELETE /api/v1/artists/artist-1/favorite"))
        assertTrue(paths.contains("PUT /api/v1/artists/artist-1/rating"))
        assertTrue(paths.contains("DELETE /api/v1/artists/artist-1/rating"))
        assertTrue(paths.contains("PUT /api/v1/artists/artist-1/dislike"))
        assertTrue(paths.contains("DELETE /api/v1/artists/artist-1/dislike"))
        assertTrue(paths.contains("PUT /api/v1/artists/artist-1/pin"))
        assertTrue(paths.contains("DELETE /api/v1/artists/artist-1/pin"))
        assertTrue(paths.contains("GET /api/v1/favorites/artists"))
        assertTrue(paths.contains("PUT /api/v1/releases/release-1/favorite"))
        assertTrue(paths.contains("DELETE /api/v1/releases/release-1/favorite"))
        assertTrue(paths.contains("PUT /api/v1/releases/release-1/rating"))
        assertTrue(paths.contains("DELETE /api/v1/releases/release-1/rating"))
        assertTrue(paths.contains("PUT /api/v1/releases/release-1/dislike"))
        assertTrue(paths.contains("DELETE /api/v1/releases/release-1/dislike"))
        assertTrue(paths.contains("PUT /api/v1/releases/release-1/pin"))
        assertTrue(paths.contains("DELETE /api/v1/releases/release-1/pin"))
        assertTrue(paths.contains("PUT /api/v1/tracks/track-1/dislike"))
        assertTrue(paths.contains("DELETE /api/v1/tracks/track-1/dislike"))
        assertTrue(paths.contains("PUT /api/v1/tracks/track-1/pin"))
        assertTrue(paths.contains("DELETE /api/v1/tracks/track-1/pin"))
    }

    @Test fun queueSnapshotRoundTripKeepsStableIdentityWithoutTransportUrls() = runBlocking {
        signIn()
        val account = AccountScope(server.url.trimEnd('/'), "account-1")
        val track = Track(
            id = "track-1",
            title = "Solar Wind",
            artist = "Aurora",
            albumId = "release-1",
            albumTitle = "Northern Lights",
            durationMs = 32_000,
            artwork = org.melodee.android.model.Artwork.Local(0),
            assetId = "asset-1",
            assetDigest = "digest-1",
            assetFormat = "ogg",
            favorite = true,
            rating = 4,
        )
        queueStore.save(
            account,
            PlaybackSnapshot(
                entries = listOf(QueueEntry("entry-1", track)),
                currentIndex = 0,
                positionMs = 12_345,
                shuffle = false,
                repeatMode = 0,
                shuffleOrder = listOf(0),
                context = QueueContext.ALBUM,
                contextId = "release-1",
            ),
        )
        val restored = queueStore.load(account)
        assertNotNull(restored)
        val restoredTrack = restored!!.entries.single().track
        assertEquals("asset-1", restoredTrack.assetId)
        assertEquals("digest-1", restoredTrack.assetDigest)
        assertEquals(4, restoredTrack.rating)
        // A queue snapshot is scoped to its account.
        assertNull(queueStore.load(account.copy(accountId = "other")))
    }

    @Test fun signInCredentialIsScopedAndNotRenewable() = runBlocking {
        signIn()
        val credential = store.value!!.credential
        assertEquals("fixture-device-token", credential.accessToken)
        assertEquals(org.melodee.core.auth.CredentialKind.DEVICE, credential.kind)
        assertTrue(credential.scopes.contains("catalog.read"))
        assertFalse(credential.renewable)
        val identity = StreamIdentity(
            serverId = server.url.trimEnd('/'),
            accountId = "account-1",
            trackId = "track-1",
            assetId = "asset-1",
            assetDigest = "digest-1",
            format = "ogg",
        )
        assertTrue(identity.cacheKey().startsWith("audio-v1-"))
    }

    private class MemorySessionStore : SessionStore {
        var value: StoredCredential? = null
        override suspend fun read(): StoredCredential? = value
        override suspend fun write(session: StoredCredential?) { value = session }
    }

    private class MemoryAccountStore : AccountMetadataStore {
        private val state = MutableStateFlow<LiveAccount?>(null)
        private var metadata = CredentialMetadata()
        override val accountFlow: Flow<LiveAccount?> = state
        override suspend fun current(): LiveAccount? = state.value
        override suspend fun save(metadata: LiveAccount) { state.value = metadata }
        override suspend fun clear() { state.value = null }
        override suspend fun lastServer(): String? = state.value?.serverId
        override suspend fun saveLastServer(serverId: String) = Unit
        override suspend fun saveCredentialMetadata(metadata: CredentialMetadata) { this.metadata = metadata }
        override suspend fun credentialMetadata(): CredentialMetadata = metadata
    }
}
