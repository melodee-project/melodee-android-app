package org.melodee.android.live.report

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.RecordedRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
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

class PlaybackPresenceReporterTest {
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var api: MelodeeApi
    private lateinit var account: AccountScope
    private lateinit var reporter: PlaybackPresenceReporter

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
        val origin = OriginPolicy.normalize(server.url("/").toString(), allowInsecureLoopback = true).getOrThrow()
        account = AccountScope(origin.id, "account-1")
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = LiveSessionManager(
            api = api,
            store = MemorySessionStore(
                StoredCredential(
                    Credential(
                        account = account,
                        kind = CredentialKind.DEVICE,
                        accessToken = "token",
                        expiresAtMillis = 999_999_999,
                    ),
                ),
            ),
            accountStore = MemoryAccountStore(origin.id),
            scope = scope,
            allowInsecureLoopback = true,
            nowMillis = { 1_000L },
            sleep = { },
        )
        reporter = PlaybackPresenceReporter(api, session, scope) { true }
    }

    @After fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    @Test fun `presence updates are serialized and a clear follows the last observation`() {
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(204))

        reporter.update(account, "track-1", "playback-1", 42_000, 31_000, playing = true)
        val put = server.takeRequest(5, TimeUnit.SECONDS)!!
        reporter.clear(account, "track-1", "playback-1")
        val delete = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/playback/presence", put.path)
        val body = put.body.readUtf8()
        assertTrue(body.contains("\"trackId\":\"track-1\""))
        assertTrue(body.contains("\"playbackId\":\"playback-1\""))
        assertTrue(body.contains("\"playedMs\":31000"))
        assertTrue(body.contains("\"state\":\"playing\""))
        assertEquals("DELETE", delete.method)
        assertTrue(delete.path!!.startsWith("/api/v1/playback/presence?"))
        assertTrue(delete.path!!.contains("playbackId=playback-1"))
    }

    @Test fun `rapid updates coalesce to the latest state instead of an unbounded backlog`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val observed = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(observed) { observed += request.body.readUtf8() }
                if (entered.count > 0) {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
                return MockResponse().setResponseCode(204)
            }
        }
        try {
            reporter.update(account, "track-1", "playback-old", 1, 1, playing = true)
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            reporter.update(account, "track-2", "playback-superseded", 2, 2, playing = true)
            reporter.update(account, "track-3", "playback-latest", 3, 3, playing = false)
            release.countDown()
            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline &&
                synchronized(observed) { observed.size } < 2
            ) {
                Thread.sleep(10)
            }
        } finally {
            release.countDown()
        }
        synchronized(observed) {
            assertEquals(2, observed.size)
            assertTrue(observed.last().contains("\"playbackId\":\"playback-latest\""))
            assertTrue(observed.last().contains("\"state\":\"paused\""))
        }
    }

    @Test fun `operations for a different account are not sent with the current credential`() {
        server.enqueue(MockResponse().setResponseCode(204))

        reporter.update(AccountScope(account.serverId, "account-2"), "track-bad", "playback-bad", 1, 1, true)
        reporter.update(account, "track-good", "playback-good", 2, 2, true)

        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"trackId\":\"track-good\""))
        assertEquals(1, server.requestCount)
    }

    private class MemorySessionStore(var value: StoredCredential?) : SessionStore {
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
