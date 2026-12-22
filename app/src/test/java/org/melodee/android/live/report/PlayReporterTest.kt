package org.melodee.android.live.report

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.melodee.android.data.PendingPlayDao
import org.melodee.android.data.PendingPlayEntity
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
import org.melodee.core.report.PendingPlay
import org.melodee.core.report.PlayCompletion

class PlayReporterTest {
    private lateinit var server: MockWebServer
    private lateinit var api: MelodeeApi
    private lateinit var dao: FakePendingPlayDao
    private var nowMillis = 1_000L

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
        dao = FakePendingPlayDao()
    }

    @After fun tearDown() {
        server.shutdown()
    }

    private fun reporter(
        scope: kotlinx.coroutines.CoroutineScope,
        signedIn: Boolean = true,
        onQualifiedPlay: () -> Unit = {},
    ): PlayReporter {
        val origin = OriginPolicy.normalize(server.url("/").toString(), allowInsecureLoopback = true).getOrThrow()
        val store = MemorySessionStore(
            if (signedIn) {
                StoredCredential(
                    Credential(
                        account = AccountScope(origin.id, "account-1"),
                        kind = CredentialKind.DEVICE,
                        accessToken = "token",
                        expiresAtMillis = 999_999_999,
                    ),
                )
            } else {
                null
            },
        )
        val session = LiveSessionManager(
            api = api,
            store = store,
            accountStore = MemoryAccountStore(origin.id),
            scope = scope,
            allowInsecureLoopback = true,
            nowMillis = { 1_000L },
            sleep = { },
        )
        return PlayReporter(
            dao,
            session,
            api,
            scope,
            now = { nowMillis },
            onQualifiedPlay = onQualifiedPlay,
        )
    }

    private fun play(id: String = "event-1") = PendingPlay(
        eventId = id,
        trackId = "track-1",
        playedMs = 45_000,
        completion = PlayCompletion.COMPLETED,
        occurredAtMillis = 10L,
    )

    @Test fun `an event is durable before it is dispatched and removed after acknowledgement`() = runTest {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"eventId":"event-1","recorded":true}"""))
        val reporter = reporter(this)
        val account = AccountScope(server.url("/").toString().trimEnd('/'), "account-1")
        reporter.enqueue(account, play())
        assertEquals(1, dao.rows.size)

        val acknowledged = reporter.flush()
        assertEquals(1, acknowledged)
        assertTrue(dao.rows.isEmpty())
        val request = server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)!!
        assertEquals("/api/v1/plays", request.path)
        assertTrue(request.body.readUtf8().contains("\"eventId\":\"event-1\""))
    }

    @Test fun `a qualified server decision invalidates listener-derived views`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(201)
                .setBody("""{"eventId":"event-1","qualification":"qualified","recorded":true}"""),
        )
        var qualified = 0
        val reporter = reporter(this) { qualified += 1 }
        reporter.enqueue(AccountScope(server.url("/").toString().trimEnd('/'), "account-1"), play())

        assertEquals(1, reporter.flush())
        assertEquals(1, qualified)
    }

    @Test fun `a transient failure keeps the event for a later idempotent retry`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"code":"unavailable","message":"x"}}"""))
        val reporter = reporter(this)
        reporter.enqueue(AccountScope(server.url("/").toString().trimEnd('/'), "account-1"), play())
        assertEquals(0, reporter.flush())
        assertEquals(1, dao.rows.size)
        assertEquals(1, dao.rows.values.single().attempts)

        // The failed attempt owns a 30 s retry window.
        nowMillis += 30_000L
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"eventId":"event-1","recorded":false}"""))
        assertEquals(1, reporter.flush())
        assertTrue(dao.rows.isEmpty())
        // The replay reuses the same event id, so the server can deduplicate it.
        val first = server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)!!
        val second = server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)!!
        assertTrue(first.body.readUtf8().contains("\"eventId\":\"event-1\""))
        assertTrue(second.body.readUtf8().contains("\"eventId\":\"event-1\""))
    }

    @Test fun `a permission failure stops the flush without dropping the event`() = runTest {
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":{"code":"forbidden","message":"x"}}"""))
        val reporter = reporter(this)
        reporter.enqueue(AccountScope(server.url("/").toString().trimEnd('/'), "account-1"), play())
        assertEquals(0, reporter.flush())
        assertEquals(1, dao.rows.size)
    }

    @Test fun `an unsent event survives process death because only the outbox is authoritative`() = runTest {
        val reporter = reporter(this)
        reporter.enqueue(AccountScope(server.url("/").toString().trimEnd('/'), "account-1"), play())
        // A new reporter instance with the same durable rows retries the same identity.
        val restarted = reporter(this)
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"eventId":"event-1","recorded":true}"""))
        assertEquals(1, restarted.flush())
        assertTrue(dao.rows.isEmpty())
    }

    @Test fun `a failed attempt is not retried before its backoff elapses`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"code":"unavailable","message":"x"}}"""))
        val reporter = reporter(this)
        reporter.enqueue(AccountScope(server.url("/").toString().trimEnd('/'), "account-1"), play())
        assertEquals(0, reporter.flush())
        assertEquals(1, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"eventId":"event-1","recorded":false}"""))
        nowMillis += 29_999L
        assertEquals(0, reporter.flush())
        assertEquals(1, server.requestCount)
        assertEquals(1, dao.rows.values.single().attempts)

        nowMillis += 1L
        assertEquals(1, reporter.flush())
        assertTrue(dao.rows.isEmpty())
        assertEquals(2, server.requestCount)
    }

    @Test fun `retry backoff grows after a second failed attempt`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"code":"unavailable","message":"x"}}"""))
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"code":"unavailable","message":"x"}}"""))
        val reporter = reporter(this)
        reporter.enqueue(AccountScope(server.url("/").toString().trimEnd('/'), "account-1"), play())

        assertEquals(0, reporter.flush())
        nowMillis += 30_000L
        assertEquals(0, reporter.flush())
        assertEquals(2, server.requestCount)
        assertEquals(2, dao.rows.values.single().attempts)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"eventId":"event-1","recorded":false}"""))
        nowMillis += 59_999L
        assertEquals(0, reporter.flush())
        assertEquals(2, server.requestCount)

        nowMillis += 1L
        assertEquals(1, reporter.flush())
        assertEquals(3, server.requestCount)
    }

    @Test fun `concurrent flushes serialize and send one request per event`() = runTest {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"eventId":"event-1","recorded":true}"""))
        val reporter = reporter(this)
        reporter.enqueue(AccountScope(server.url("/").toString().trimEnd('/'), "account-1"), play())

        val first = async { reporter.flush() }
        val second = async { reporter.flush() }

        assertEquals(1, first.await() + second.await())
        assertEquals(1, server.requestCount)
        assertTrue(dao.rows.isEmpty())
    }

    private class FakePendingPlayDao : PendingPlayDao {
        val rows = linkedMapOf<String, PendingPlayEntity>()
        override suspend fun pending(accountKey: String, limit: Int): List<PendingPlayEntity> =
            rows.values.filter { it.accountKey == accountKey && it.attempts < 5 }
                .sortedBy { it.occurredAtMillis }.take(limit)

        override suspend fun insert(play: PendingPlayEntity) {
            rows.putIfAbsent(play.eventId, play)
        }

        override suspend fun markAttempt(eventId: String, now: Long) {
            rows[eventId]?.let { rows[eventId] = it.copy(attempts = it.attempts + 1, lastAttemptAtMillis = now) }
        }

        override suspend fun delete(eventId: String) { rows.remove(eventId) }
        override suspend fun deleteAccount(accountKey: String) { rows.values.removeAll { it.accountKey == accountKey } }
        override suspend fun clear() = rows.clear()
    }

    private class MemorySessionStore(var value: StoredCredential?) : SessionStore {
        override suspend fun read(): StoredCredential? = value
        override suspend fun write(session: StoredCredential?) { value = session }
    }

    private class MemoryAccountStore(private val serverId: String) : AccountMetadataStore {
        private val state = MutableStateFlow<LiveAccount?>(LiveAccount(serverId, "account-1", "Listener"))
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
