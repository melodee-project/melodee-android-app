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
import org.melodee.android.model.ShuffleMix
import org.melodee.android.model.ShuffleSource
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
    private lateinit var session: LiveSessionManager
    private lateinit var origin: org.melodee.android.live.api.ServerOrigin

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        origin = OriginPolicy.normalize(server.url("/").toString(), allowInsecureLoopback = true).getOrThrow()
        val api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
        session = LiveSessionManager(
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

    @Test fun `account avatar encodes revision as a query parameter`() = runTest {
        server.enqueue(
            json(
                """
                {"id":"account-1","username":"listener","displayName":"Listener","avatarRevision":1}
                """,
            ),
        )

        val avatar = catalog.accountAvatar()

        val request = server.takeRequest()
        assertEquals("/api/v1/auth/principal", request.path)
        assertEquals(Artwork.Remote("${origin.id}/api/v1/profile/avatar?revision=1"), avatar)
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

    @Test fun `a shuffle mix page keeps its source filters seed and cursor`() = runTest {
        server.enqueue(json("""
            {"items":[{"id":"track-1","title":"First","durationMs":180000}],
             "nextCursor":"next-page"}
        """))

        val page = catalog.shuffleMixPage(
            ShuffleMix(ShuffleSource.FAVORITES, 4),
            seed = "mix-seed",
            cursor = "cursor-1",
            limit = 100,
        )

        val request = server.takeRequest()
        val path = request.path!!
        assertTrue(path.startsWith("/api/v1/tracks/random?"))
        assertTrue(path.contains("favoriteOnly=true"))
        assertTrue(path.contains("seed=mix-seed"))
        assertTrue(path.contains("cursor=cursor-1"))
        assertTrue(path.contains("excludeDislikedReleases=true"))
        assertTrue(path.contains("excludeDislikedArtists=true"))
        assertEquals("track-1", page.items.single().id)
        assertEquals("next-page", page.nextCursor)
    }

    @Test fun `playlist list rows carry opt-in dynamic counts without any evaluation call`() = runTest {
        server.enqueue(json("""
            {"items":[{"id":"playlist-dynamic","title":"Fresh Finds","kind":"dynamic",
              "revision":7,"entryCount":0,"resultCount":25,"hasMoreMatches":true}],
             "nextCursor":null}
        """))

        val page = catalog.playlists(cursor = null, limit = 25, includeDynamicCounts = true)

        val request = server.takeRequest()
        assertTrue(request.path!!.contains("includeDynamicCounts=true"))
        val playlist = page.items.single()
        assertEquals(7L, playlist.revision)
        assertEquals(25, playlist.resultCount)
        assertTrue(playlist.hasMoreMatches)
        assertEquals(1, server.requestCount)
    }

    @Test fun `a dynamic detail with no evaluation is an error rather than an empty playlist`() = runTest {
        server.enqueue(json("""
            {"id":"playlist-dynamic","title":"Fresh Finds","kind":"dynamic","visibility":"public",
             "entryCount":0}
        """))

        val result = runCatching { catalog.playlistTracksPage("playlist-dynamic") }

        assertTrue(result.isFailure)
        val request = server.takeRequest()
        assertTrue(request.path!!.startsWith("/api/v1/playlists/playlist-dynamic"))
        assertFalse(request.path!!.contains("/evaluations"))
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

    @Test fun `a lowered server maximum limits requests and Auto still fills a logical page`() = runTest {
        installPageLimits(max = 10, default = 10)
        server.enqueue(releasePage(1, 10, "c2"))
        server.enqueue(releasePage(11, 20, "c3"))
        server.enqueue(releasePage(21, 30, "c4"))
        server.enqueue(releasePage(31, 40, "c5"))
        server.enqueue(releasePage(41, 50, "c6"))

        val first = catalog.children(LiveMusicCatalog.ALBUMS, 1, 25)
        val second = catalog.children(LiveMusicCatalog.ALBUMS, 2, 25)

        assertEquals((1..25).map { "Release $it" }, first.map { it.mediaMetadata.title.toString() })
        assertEquals((26..50).map { "Release $it" }, second.map { it.mediaMetadata.title.toString() })
        val requests = (1..5).map { server.takeRequest(5, TimeUnit.SECONDS)!! }
        assertTrue(requests.all { it.requestUrl!!.queryParameter("limit") == "10" })
        assertEquals(
            listOf(null, "c2", "c3", "c4", "c5"),
            requests.map { it.requestUrl!!.queryParameter("cursor") },
        )
    }

    @Test fun `Auto composes a full page when the server maximum is one item`() = runTest {
        installPageLimits(max = 1, default = 1)
        server.enqueue(releasePage(1, 1, "c2"))
        server.enqueue(releasePage(2, 2, "c3"))
        server.enqueue(releasePage(3, 3, null))

        val page = catalog.children(LiveMusicCatalog.ALBUMS, 1, 3)

        assertEquals(listOf("Release 1", "Release 2", "Release 3"), page.map { it.mediaMetadata.title.toString() })
        val requests = (1..3).map { server.takeRequest(5, TimeUnit.SECONDS)!! }
        assertTrue(requests.all { it.requestUrl!!.queryParameter("limit") == "1" })
    }

    @Test fun `a repeated cursor page is discarded instead of duplicating Auto rows`() = runTest {
        installPageLimits(max = 100, default = 25)
        server.enqueue(releasePage(1, 1, "loop"))
        server.enqueue(releasePage(2, 2, "loop"))

        val page = catalog.children(LiveMusicCatalog.ALBUMS, 1, 20)

        assertEquals(listOf("Release 1"), page.map { it.mediaMetadata.title.toString() })
        val requests = (1..2).map { server.takeRequest(5, TimeUnit.SECONDS)!! }
        assertEquals(listOf(null, "loop"), requests.map { it.requestUrl!!.queryParameter("cursor") })
    }

    @Test fun `a cursor-native phone page may be shorter than the requested size without losing its cursor`() = runTest {
        installPageLimits(max = 10, default = 10)
        server.enqueue(releasePage(1, 10, "next-page"))

        val page = catalog.albums(null, 25)

        assertEquals(10, page.items.size)
        assertEquals("next-page", page.nextCursor)
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("10", request.requestUrl!!.queryParameter("limit"))
    }

    @Test fun `an invalid limit refreshes capabilities and retries the read once`() = runTest {
        server.enqueue(
            json(
                """{"error":{"code":"invalid_limit","message":"limit must be between 1 and 10"}}""",
                code = 400,
            ),
        )
        server.enqueue(capabilitiesJson(max = 10, default = 10))
        server.enqueue(releasePage(1, 10, null))

        val page = catalog.albums(null, 25)

        assertEquals(10, page.items.size)
        val invalid = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("25", invalid.requestUrl!!.queryParameter("limit"))
        assertEquals("/api/v1/capabilities", server.takeRequest(5, TimeUnit.SECONDS)!!.path)
        val retried = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("10", retried.requestUrl!!.queryParameter("limit"))
        assertEquals(3, server.requestCount)
    }

    @Test fun `an invalid limit cannot create an unbounded retry loop`() = runTest {
        server.enqueue(
            json(
                """{"error":{"code":"invalid_limit","message":"limit must be between 1 and 10"}}""",
                code = 400,
            ),
        )
        server.enqueue(capabilitiesJson(max = 10, default = 10))
        server.enqueue(
            json(
                """{"error":{"code":"invalid_limit","message":"still invalid"}}""",
                code = 400,
            ),
        )

        var failure: Exception? = null
        try {
            catalog.albums(null, 25)
        } catch (error: Exception) {
            failure = error
        }

        assertTrue(failure is org.melodee.android.live.api.ApiException)
        assertEquals(3, server.requestCount)
    }

    @Test fun `a bounded voice lookup follows server cursors to its requested count`() = runTest {
        installPageLimits(max = 2, default = 2)
        server.enqueue(
            json(
                """{"items":[{"id":"t1","title":"Track 1"},{"id":"t2","title":"Track 2"}],
                    "nextCursor":"v2"}""",
            ),
        )
        server.enqueue(
            json(
                """{"items":[{"id":"t3","title":"Track 3"},{"id":"t4","title":"Track 4"}],
                    "nextCursor":"v3"}""",
            ),
        )
        server.enqueue(
            json("""{"items":[{"id":"t5","title":"Track 5"}],"nextCursor":null}"""),
        )

        val tracks = catalog.searchTracks(title = "Track", artist = null, release = null, limit = 5)

        assertEquals(listOf("t1", "t2", "t3", "t4", "t5"), tracks.map { it.id })
        val requests = (1..3).map { server.takeRequest(5, TimeUnit.SECONDS)!! }
        assertTrue(requests.all { it.requestUrl!!.queryParameter("limit") == "2" })
        assertEquals(
            listOf(null, "v2", "v3"),
            requests.map { it.requestUrl!!.queryParameter("cursor") },
        )
    }

    @Test fun `Auto search composes per-type cursors into full logical pages`() = runTest {
        installPageLimits(max = 4, default = 4)
        server.enqueue(
            json(
                """
                {"artists":[
                   {"id":"a1","name":"Artist 1"},{"id":"a2","name":"Artist 2"},
                   {"id":"a3","name":"Artist 3"},{"id":"a4","name":"Artist 4"}],
                 "releases":[
                   {"id":"r1","title":"Release 1"},{"id":"r2","title":"Release 2"},
                   {"id":"r3","title":"Release 3"},{"id":"r4","title":"Release 4"}],
                 "tracks":[
                   {"id":"t1","title":"Track 1"},{"id":"t2","title":"Track 2"},
                   {"id":"t3","title":"Track 3"},{"id":"t4","title":"Track 4"}],
                 "nextCursors":{"artists":"ac2","releases":"rc2","tracks":"tc2"}}
                """,
            ),
        )
        server.enqueue(
            json(
                """
                {"tracks":[
                   {"id":"t5","title":"Track 5"},{"id":"t6","title":"Track 6"},
                   {"id":"t7","title":"Track 7"},{"id":"t8","title":"Track 8"}],
                 "nextCursors":{"tracks":"tc3"}}
                """,
            ),
        )
        server.enqueue(
            json(
                """
                {"releases":[
                   {"id":"r5","title":"Release 5"},{"id":"r6","title":"Release 6"},
                   {"id":"r7","title":"Release 7"},{"id":"r8","title":"Release 8"}],
                 "nextCursors":{"releases":"rc3"}}
                """,
            ),
        )
        server.enqueue(
            json(
                """
                {"artists":[
                   {"id":"a5","name":"Artist 5"},{"id":"a6","name":"Artist 6"},
                   {"id":"a7","name":"Artist 7"},{"id":"a8","name":"Artist 8"}],
                 "nextCursors":{"artists":"ac3"}}
                """,
            ),
        )

        val first = catalog.search("A", 1, 10)
        val second = catalog.search("A", 2, 10)

        assertEquals(
            listOf(
                "Track 1", "Track 2", "Track 3", "Track 4",
                "Release 1", "Release 2", "Release 3", "Release 4",
                "Artist 1", "Artist 2",
            ),
            first.map { it.mediaMetadata.title.toString() },
        )
        assertEquals(
            listOf(
                "Artist 3", "Artist 4",
                "Track 5", "Track 6", "Track 7", "Track 8",
                "Release 5", "Release 6", "Release 7", "Release 8",
            ),
            second.map { it.mediaMetadata.title.toString() },
        )
        val requests = (1..4).map { server.takeRequest(5, TimeUnit.SECONDS)!! }
        assertTrue(requests.all { it.requestUrl!!.queryParameter("limit") == "4" })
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

    private suspend fun installPageLimits(max: Int, default: Int) {
        server.enqueue(capabilitiesJson(max = max, default = default))
        assertTrue(session.refreshServerPolicy().isSuccess)
        assertEquals("/api/v1/capabilities", server.takeRequest(5, TimeUnit.SECONDS)!!.path)
    }

    private fun capabilitiesJson(max: Int, default: Int): MockResponse = json(
        """
        {"apiVersion":"v1","serverVersion":"1.20.2","authentication":["bearer"],
         "defaultPageSize":$default,"maxPageSize":$max,
         "rangeStreaming":true,"streamValidator":"sha256",
         "playPolicyRevision":1,"playMinimumPlayedMs":30000,
         "playMinimumFractionBasisPoints":5000}
        """,
    )

    private fun releasePage(from: Int, to: Int, next: String?): MockResponse {
        val items = (from..to).joinToString(",") { index ->
            """
            {"id":"release-$index","title":"Release $index","kind":"real",
             "classification":"studio","originalYear":${2000 + index},"revision":1,
             "mainArtist":{"id":"artist-1","name":"Aurora"}}
            """.trimIndent().replace("\n", "")
        }
        val cursor = next?.let { "\"$it\"" } ?: "null"
        return json("""{"items":[$items],"nextCursor":$cursor}""")
    }

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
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
