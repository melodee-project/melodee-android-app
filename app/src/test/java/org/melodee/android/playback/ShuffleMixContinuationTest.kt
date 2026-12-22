package org.melodee.android.playback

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
import org.melodee.android.catalog.LiveMusicCatalog
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.auth.AccountMetadataStore
import org.melodee.android.live.auth.CredentialMetadata
import org.melodee.android.live.auth.LiveAccount
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.android.model.ListenerIndex
import org.melodee.android.model.ShuffleMix
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleSource
import org.melodee.core.auth.AccountScope
import org.melodee.core.auth.Credential
import org.melodee.core.auth.CredentialKind
import org.melodee.core.auth.SessionStore
import org.melodee.core.auth.StoredCredential
import org.melodee.core.mix.ShuffleMixPolicy
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShuffleMixContinuationTest {
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var loader: ShuffleMixPageLoader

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
        loader = ShuffleMixPageLoader(LiveMusicCatalog(api, session, allowInsecureLoopback = true))
    }

    @After fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    @Test fun `seeded favorites continue beyond twelve hundred tracks`() = runTest {
        var next: String? = "page-2"
        var start = 1
        repeat(12) { page ->
            server.enqueue(
                trackPage(start..(start + 99), if (page == 11) null else next),
            )
            start += 100
            next = "page-${page + 3}"
        }
        val mix = ShuffleMix(ShuffleSource.FAVORITES)
        var batch = loader.initial(
            ShuffleMixMode.SEEDED_CURSOR, mix, "seed-1", ListenerIndex(),
        )
        val seen = LinkedHashSet(batch.items.map { it.id })
        while (batch.state.canContinue) {
            batch = loader.next(batch.state, seen, ListenerIndex())
            seen += batch.items.map { it.id }
        }
        assertEquals(1_200, seen.size)
        assertEquals("t-1200", batch.items.last().id)
        assertTrue(batch.state.exhausted)

        val requests = List(12) { server.takeRequest(5, TimeUnit.SECONDS)!! }
        assertTrue(requests.all { it.requestUrl!!.encodedPath == "/api/v1/tracks/random" })
        assertTrue(requests.all { it.requestUrl!!.queryParameter("seed") == "seed-1" })
        assertTrue(requests.all { it.requestUrl!!.queryParameter("favoriteOnly") == "true" })
        assertEquals(null, requests.first().requestUrl!!.queryParameter("cursor"))
        assertEquals("page-2", requests[1].requestUrl!!.queryParameter("cursor"))
    }

    @Test fun `random favorites deduplicate batches without a cursor`() = runTest {
        server.enqueue(trackPage(1..100, null))
        server.enqueue(trackPage(1..100, null))
        server.enqueue(trackPage(101..200, null))
        var batch = loader.initial(
            ShuffleMixMode.RANDOM_FAVORITES,
            ShuffleMix(ShuffleSource.FAVORITES),
            seed = "",
            listenerIndex = ListenerIndex(),
        )
        val seen = batch.items.mapTo(LinkedHashSet()) { it.id }
        assertEquals(100, seen.size)

        batch = loader.next(batch.state, seen, ListenerIndex())
        assertTrue(batch.items.isEmpty())
        assertFalse(batch.state.exhausted)
        assertTrue(ShuffleMixPolicy.shouldContinueAfterEmptyRandomBatch(1))
        batch = loader.next(batch.state, seen, ListenerIndex())
        assertEquals(100, batch.items.size)
        assertEquals("t-101", batch.items.first().id)
        seen += batch.items.map { it.id }
        assertEquals(200, seen.size)

        val requests = List(3) { server.takeRequest(5, TimeUnit.SECONDS)!! }
        assertTrue(requests.all { it.requestUrl!!.queryParameter("favoriteOnly") == "true" })
        assertTrue(requests.all { it.requestUrl!!.queryParameter("cursor") == null })
        assertTrue(requests.all { it.requestUrl!!.queryParameter("seed") == null })
    }

    @Test fun `favorites cursor pages continue and filter the current dislike index`() = runTest {
        server.enqueue(trackPage(1..100, "fav-2"))
        server.enqueue(trackPage(101..200, null))
        var batch = loader.initial(
            ShuffleMixMode.FAVORITES_CURSOR,
            ShuffleMix(ShuffleSource.FAVORITES),
            seed = "",
            listenerIndex = ListenerIndex(dislikedTracks = setOf("t-1")),
        )
        val seen = batch.items.mapTo(LinkedHashSet()) { it.id }
        assertFalse(seen.contains("t-1"))
        assertEquals(99, seen.size)
        assertEquals("fav-2", batch.state.nextCursor)

        val currentIndex = ListenerIndex(dislikedTracks = setOf("t-150"))
        batch = loader.next(batch.state, seen, currentIndex)
        assertFalse(batch.items.any { it.id == "t-150" })
        assertEquals(99, batch.items.size)
        assertTrue(batch.state.exhausted)

        val first = server.takeRequest(5, TimeUnit.SECONDS)!!
        val second = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/favorites", first.requestUrl!!.encodedPath)
        assertEquals(null, first.requestUrl!!.queryParameter("cursor"))
        assertEquals("fav-2", second.requestUrl!!.queryParameter("cursor"))
    }

    private fun trackPage(ids: IntRange, next: String?): MockResponse {
        val items = ids.joinToString(",") { id ->
            """{"id":"t-$id","title":"Song $id","durationMs":180000,"favorite":true}"""
        }
        val nextJson = next?.let { "\"$it\"" } ?: "null"
        return MockResponse().setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody("""{"items":[$items],"nextCursor":$nextJson}""")
    }

    private class MemorySessionStore(private var value: StoredCredential?) : SessionStore {
        override suspend fun read(): StoredCredential? = value
        override suspend fun write(session: StoredCredential?) { value = session }
    }

    private class MemoryAccountStore(
        private val serverId: String,
        private val accountId: String = "account-1",
    ) : AccountMetadataStore {
        private val state = MutableStateFlow<LiveAccount?>(LiveAccount(serverId, accountId, "Listener"))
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
