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
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.auth.AccountMetadataStore
import org.melodee.android.live.auth.CredentialMetadata
import org.melodee.android.live.auth.LiveAccount
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.core.auth.AccountScope
import org.melodee.core.auth.Credential
import org.melodee.core.auth.CredentialKind
import org.melodee.core.auth.SessionStore
import org.melodee.core.auth.StoredCredential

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
