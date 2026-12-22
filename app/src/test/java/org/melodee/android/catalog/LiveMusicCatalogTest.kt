package org.melodee.android.catalog

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.auth.AccountMetadataStore
import org.melodee.android.live.auth.CredentialMetadata
import org.melodee.android.live.auth.LiveAccount
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.android.model.Artwork
import org.melodee.android.model.Playlist
import org.melodee.android.model.isDynamicPlaylist
import org.melodee.core.auth.AccountScope
import org.melodee.core.auth.Credential
import org.melodee.core.auth.CredentialKind
import org.melodee.core.auth.SessionStore
import org.melodee.core.auth.StoredCredential
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveMusicCatalogTest {
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var catalog: LiveMusicCatalog

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val origin = OriginPolicy.normalize(server.url("/").toString(), allowInsecureLoopback = true).getOrThrow()
        val api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
        val session = LiveSessionManager(
            api = api,
            store = MemorySessionStore(
                StoredCredential(
                    Credential(
                        account = AccountScope(origin.id, "account-1"),
                        kind = CredentialKind.DEVICE,
                        accessToken = "token",
                        expiresAtMillis = 9_999_999_999,
                    ),
                ),
            ),
            accountStore = MemoryAccountStore(origin.id),
            scope = scope,
            allowInsecureLoopback = true,
            nowMillis = { 1_000L },
            sleep = { },
        )
        catalog = LiveMusicCatalog(api, session, allowInsecureLoopback = true)
    }

    @After fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    @Test fun `artist relationships map verified facts`() = runTest {
        server.enqueue(
            json(
                """
                {"items":[{
                  "id":"relationship-1","direction":"source","relationshipType":"member_of",
                  "label":"Member of","sourceArtistId":"artist-1","targetArtistId":"artist-2",
                  "relatedArtistId":"artist-2","relatedArtistName":"Borealis",
                  "relatedArtistRetired":false,"startYear":2001,"ended":false,
                  "verificationStatus":"verified","createdAtMillis":101,"updatedAtMillis":102
                }]}
                """,
            ),
        )

        val relationships = catalog.artistRelationships("artist-1")

        val request = server.takeRequest()
        assertEquals("/api/v1/artists/artist-1/relationships", request.path)
        assertEquals("Bearer token", request.getHeader("Authorization"))
        val relationship = relationships.single()
        assertEquals("relationship-1", relationship.id)
        assertEquals("member_of", relationship.relationshipType)
        assertEquals("Member of", relationship.label)
        assertEquals("artist-2", relationship.relatedArtistId)
        assertEquals("Borealis", relationship.relatedArtistName)
        assertEquals(2001, relationship.startYear)
    }

    @Test fun `a 404 relationship response is an empty list for pre-1_6 servers`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))

        val relationships = catalog.artistRelationships("artist-1")

        assertTrue(relationships.isEmpty())
        assertEquals("/api/v1/artists/artist-1/relationships", server.takeRequest().path)
    }

    @Test fun `random tracks request the eligible mix and map summaries`() = runTest {
        server.enqueue(
            json(
                """
                {"items":[{"id":"track-1","title":"Solar Wind","durationMs":198000,"favorite":false}],
                 "nextCursor":null}
                """,
            ),
        )

        val tracks = catalog.randomTracks(limit = 25)

        val request = server.takeRequest()
        assertTrue(request.path!!.startsWith("/api/v1/tracks/random?"))
        assertTrue(request.path!!.contains("limit=25"))
        assertTrue(request.path!!.contains("excludeDisliked=true"))
        assertEquals("track-1", tracks.single().id)
        assertEquals(198_000, tracks.single().durationMs)
    }

    @Test fun `public catalog dynamic playlists are mapped with kind and zero entry count`() = runTest {
        server.enqueue(
            json(
                """
                {"items":[
                  {"id":"playlist-dynamic","ownerId":"owner-1","title":"Fresh Finds",
                   "kind":"dynamic","visibility":"public","entryCount":0,"owned":false,"revision":4},
                  {"id":"playlist-static","ownerId":"owner-1","title":"Road Mix",
                   "kind":"static","visibility":"private","entryCount":4,"owned":true,"revision":2}
                ],"nextCursor":null}
                """,
            ),
        )

        val page = catalog.playlists()

        val request = server.takeRequest()
        assertTrue(request.path!!.startsWith("/api/v1/playlists?"))
        assertEquals(2, page.items.size)
        val dynamic = page.items.first { it.id == "playlist-dynamic" }
        assertEquals("dynamic", dynamic.kind)
        assertEquals(0, dynamic.entryCount)
        assertEquals("public", dynamic.visibility)
        assertTrue(dynamic.isDynamicPlaylist())
        assertFalse(page.items.first { it.id == "playlist-static" }.isDynamicPlaylist())
    }

    @Test fun `search maps complete server match totals`() = runTest {
        server.enqueue(
            json(
                """
                {"artists":[],"releases":[],"tracks":[],
                 "nextCursors":{"artists":"next-artist"},
                 "counts":{"artists":4,"releases":5,"tracks":6}}
                """,
            ),
        )

        val results = catalog.searchDomain("northern", "artists", 25, null)

        val request = server.takeRequest()
        assertTrue(request.path!!.startsWith("/api/v1/search?"))
        assertTrue(request.path!!.contains("type=artists"))
        assertEquals(4L, results.counts?.artists)
        assertEquals(5L, results.counts?.albums)
        assertEquals(6L, results.counts?.tracks)
        assertEquals("next-artist", results.nextArtistCursor)
    }

    @Test fun `dynamic playlist count reads one bounded evaluation and cancels it`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(201).addHeader("Content-Type", "application/json")
                .setBody(
                    """{"evaluationId":"evaluation-1","resultCount":25,"hasMoreMatches":true,""" +
                        """"evaluatedAtMillis":1,"expiresAtMillis":2,"mode":"explicit",""" +
                        """"appliedPolicy":{"order":"random","maxTracks":25},""" +
                        """"knownDurationMillis":0,"unknownDurationCount":0,"items":[]}""",
                ),
        )
        server.enqueue(MockResponse().setResponseCode(204))

        val count = catalog.dynamicPlaylistCount("playlist-dynamic", revision = 7)

        assertEquals(7L, count?.revision)
        assertEquals(25, count?.count)
        assertTrue(count?.hasMoreMatches == true)
        val create = server.takeRequest()
        assertEquals("POST", create.method)
        assertEquals("/api/v1/playlists/playlist-dynamic/evaluations", create.path)
        assertTrue(create.getHeader("Idempotency-Key")!!.isNotBlank())
        val body = create.body.readUtf8()
        assertTrue(body.contains("\"revision\":7"))
        assertTrue(body.contains("\"pageSize\":1"))
        val cancel = server.takeRequest()
        assertEquals("DELETE", cancel.method)
        assertEquals("/api/v1/playlist-evaluations/evaluation-1", cancel.path)
    }

    @Test fun `dynamic playlist count falls back to bounded detail pages when a policy is required`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(409).addHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"result_policy_required","message":"save a policy"}}"""),
        )
        server.enqueue(json("""
            {"id":"playlist-dynamic","kind":"dynamic","evaluated":{
              "items":[{"id":"track-1","title":"First"},{"id":"track-2","title":"Second"}],
              "nextCursor":"next"}}
        """))
        server.enqueue(json("""
            {"id":"playlist-dynamic","kind":"dynamic","evaluated":{
              "items":[{"id":"track-3","title":"Third"}],"nextCursor":null}}
        """))

        val count = catalog.dynamicPlaylistCount("playlist-dynamic", revision = 3)

        assertEquals(3, count?.count)
        assertEquals(false, count?.hasMoreMatches)
        assertEquals("/api/v1/playlists/playlist-dynamic/evaluations", server.takeRequest().path)
        assertEquals("/api/v1/playlists/playlist-dynamic?limit=100", server.takeRequest().path)
        val second = server.takeRequest()
        assertEquals("/api/v1/playlists/playlist-dynamic?limit=100&cursor=next", second.path)
    }

    @Test fun `dynamic playlist tracks re-evaluate on every call while static tracks stay cached`() = runTest {
        // Two dynamic evaluations: the second open must issue its own server read and
        // use the newly evaluated membership, not the first cached list.
        server.enqueue(
            json(
                """
                {"id":"playlist-dynamic","title":"Fresh Finds","kind":"dynamic",
                 "visibility":"public","entryCount":0,
                 "entries":[],
                 "evaluated":{"items":[{"id":"track-1","title":"First"},{"id":"track-2","title":"Second"}]}}
                """,
            ),
        )
        val first = catalog.playlistTracks("playlist-dynamic")
        server.enqueue(
            json(
                """
                {"id":"playlist-dynamic","title":"Fresh Finds","kind":"dynamic",
                 "visibility":"public","entryCount":0,
                 "entries":[],
                 "evaluated":{"items":[{"id":"track-3","title":"Third"}]}}
                """,
            ),
        )
        val second = catalog.playlistTracks("playlist-dynamic")

        assertEquals(listOf("track-1", "track-2"), first.map { it.id })
        assertEquals(listOf("track-3"), second.map { it.id })
        assertEquals(2, server.requestCount)
        assertEquals("/api/v1/playlists/playlist-dynamic?limit=100", server.takeRequest().path)
        assertEquals("/api/v1/playlists/playlist-dynamic?limit=100", server.takeRequest().path)

        // A static playlist has stored entries and remains a cached first read.
        server.enqueue(
            json(
                """
                {"id":"playlist-static","title":"Road Mix","kind":"static",
                 "visibility":"private","entryCount":2,
                 "entries":[
                   {"id":"entry-1","trackId":"track-a","title":"Alpha","position":1,"available":true},
                   {"id":"entry-2","trackId":"track-b","title":"Beta","position":2,"available":true}
                 ]}
                """,
            ),
        )
        val staticFirst = catalog.playlistTracks("playlist-static")
        val staticSecond = catalog.playlistTracks("playlist-static")

        assertEquals(listOf("track-a", "track-b"), staticFirst.map { it.id })
        assertEquals(staticFirst, staticSecond)
        assertEquals(3, server.requestCount)
    }

    @Test fun `dynamic playlist browse nodes report a dynamic label instead of zero songs`() {
        val dynamic = Playlist(
            id = "playlist-dynamic", title = "Fresh Finds", description = null,
            artwork = Artwork.Local(0), entryCount = 0, kind = "dynamic",
            visibility = "public", owned = false, revision = 1,
        )
        val described = dynamic.copy(description = "Fresh every morning")
        val static = dynamic.copy(
            id = "playlist-static", title = "Road Mix", kind = "static",
            visibility = "private", entryCount = 4, description = null,
        )

        assertEquals("Dynamic playlist", catalog.playlistNode(dynamic).mediaMetadata.subtitle.toString())
        assertEquals("Fresh every morning", catalog.playlistNode(described).mediaMetadata.subtitle.toString())
        assertEquals("4 songs", catalog.playlistNode(static).mediaMetadata.subtitle.toString())
    }

    @Test fun `catalog caches are bounded LRU maps with the documented capacities`() {
        val capacities = mapOf(
            "tracksById" to CatalogCacheLimits.TRACKS,
            "albumsById" to CatalogCacheLimits.ALBUMS,
            "artistsById" to CatalogCacheLimits.ARTISTS,
            "playlistsById" to CatalogCacheLimits.PLAYLISTS,
            "albumTracks" to CatalogCacheLimits.ALBUM_TRACKS,
            "playlistTracks" to CatalogCacheLimits.PLAYLIST_TRACKS,
            "nodeChains" to CatalogCacheLimits.NODE_CHAINS,
            "searchChains" to CatalogCacheLimits.SEARCH_CHAINS,
        )

        capacities.forEach { (fieldName, capacity) ->
            val cache = cache<String, Any>(fieldName)
            assertEquals("$fieldName capacity", capacity, cache.maxEntries)
            repeat(capacity + 1) { index -> cache["key-$index"] = "value-$index" }
            assertEquals("$fieldName size", capacity, cache.size)
            assertFalse("$fieldName should evict the oldest entry", cache.containsKey("key-0"))
            assertTrue("$fieldName should keep the newest entry", cache.containsKey("key-$capacity"))
        }
    }

    @Test fun `accessing an entry makes it most recently used`() {
        val cache = BoundedLruMap<String, String>(3)
        cache["a"] = "1"
        cache["b"] = "2"
        cache["c"] = "3"

        // Refresh the oldest entry, then add a fourth.
        assertEquals("1", cache["a"])
        cache["d"] = "4"

        assertFalse(cache.containsKey("b"))
        assertTrue(cache.containsKey("a"))
        assertTrue(cache.containsKey("c"))
        assertTrue(cache.containsKey("d"))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <K, V> cache(fieldName: String): BoundedLruMap<K, V> {
        val field = LiveMusicCatalog::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(catalog) as BoundedLruMap<K, V>
    }

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "application/json")
        .setBody(body.trimIndent())

    private class MemorySessionStore(private var value: StoredCredential?) : SessionStore {
        override suspend fun read(): StoredCredential? = value
        override suspend fun write(session: StoredCredential?) { value = session }
    }

    private class MemoryAccountStore(
        private val serverId: String,
        private val accountId: String = "account-1",
    ) : AccountMetadataStore {
        private val state = MutableStateFlow<LiveAccount?>(
            LiveAccount(serverId, accountId, "Listener"),
        )
        override val accountFlow: Flow<LiveAccount?> = state
        override suspend fun current(): LiveAccount? = state.value
        override suspend fun save(metadata: LiveAccount) { state.value = metadata }
        override suspend fun clear() { state.value = null }
        override suspend fun lastServer(): String? = serverId
        override suspend fun saveLastServer(serverId: String) = Unit
        override suspend fun saveCredentialMetadata(metadata: CredentialMetadata) = Unit
        override suspend fun credentialMetadata(): CredentialMetadata = CredentialMetadata()
    }
}
