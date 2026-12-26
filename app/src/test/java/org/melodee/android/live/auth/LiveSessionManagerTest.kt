package org.melodee.android.live.auth

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.melodee.android.live.api.ForbiddenApiException
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.OriginPolicy
import org.melodee.core.auth.AccountScope
import org.melodee.core.auth.Credential
import org.melodee.core.auth.CredentialKind
import org.melodee.core.auth.CredentialRotator
import org.melodee.core.auth.RotationResult
import org.melodee.core.auth.SessionStore
import org.melodee.core.auth.StoredCredential

class LiveSessionManagerTest {
    private lateinit var server: MockWebServer
    private lateinit var api: MelodeeApi
    private lateinit var store: MemorySessionStore
    private lateinit var accounts: MemoryAccountStore
    private var cleared = 0
    private var now = 1_000L

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
        store = MemorySessionStore()
        accounts = MemoryAccountStore()
        cleared = 0
        now = 1_000L
    }

    @After fun tearDown() {
        server.shutdown()
    }

    private fun manager(scope: kotlinx.coroutines.CoroutineScope, rotator: CredentialRotator? = null) =
        LiveSessionManager(
            api = api,
            store = store,
            accountStore = accounts,
            scope = scope,
            allowInsecureLoopback = true,
            onSessionCleared = { cleared++ },
            rotator = rotator,
            nowMillis = { now },
            sleep = { },
        )

    @Test fun `device sign-in discovers, requests a code, polls and installs a scoped credential`() = runTest {
        server.enqueue(capabilities())
        server.enqueue(deviceCode())
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"code":"authorization_pending","message":"x"}}""").addHeader("Content-Type", "application/json"))
        server.enqueue(deviceToken(expiresIn = 2_592_000))
        server.enqueue(principal())
        val manager = manager(this)
        var prompt: DeviceLoginPrompt? = null

        val result = manager.signIn(
            rawOrigin = server.url("/").toString(),
            onPrompt = { prompt = it },
        )

        assertTrue(result is LiveLoginResult.Success)
        val issued = prompt ?: error("the approval prompt was never shown")
        assertEquals("ABCD-EFGH", issued.userCode)
        assertTrue(issued.verificationUri.startsWith(server.url("/").toString().trimEnd('/')))

        val credential = store.value?.credential
        assertNotNull(credential)
        assertEquals(CredentialKind.DEVICE, credential!!.kind)
        assertEquals("issued-token", credential.accessToken)
        assertEquals(now + 2_592_000_000L, credential.expiresAtMillis)
        assertEquals(listOf("catalog.read", "playback.report"), credential.scopes)
        assertEquals("account-1", accounts.current()?.accountId)
        assertEquals("Listener", accounts.current()?.username)
        assertEquals(CredentialKind.DEVICE.name, accounts.credentialMetadata().kind)

        // The first request is the public capability document; the code request
        // carries the registered Android client id and the least-privilege scopes.
        val discovery = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/auth/capabilities", discovery.path)
        assertNull(discovery.getHeader("Authorization"))
        val codeRequest = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/auth/device/code", codeRequest.path)
        val codeBody = codeRequest.body.readUtf8()
        assertTrue(codeBody.contains("\"clientId\":\"${LiveSessionManager.ANDROID_CLIENT_ID}\""))
        assertFalse(codeBody.contains("secret"))
    }

    @Test fun `an unregistered android client is reported as a deployment gap`() = runTest {
        server.enqueue(capabilities())
        server.enqueue(
            MockResponse().setResponseCode(400)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"invalid_client","message":"unregistered"}}"""),
        )
        val manager = manager(this)
        val result = manager.signIn(server.url("/").toString()) { }
        assertTrue(result is LiveLoginResult.Failure)
        val message = (result as LiveLoginResult.Failure).message
        assertTrue(message.contains("MELODEE_DEVICE_CLIENT_IDS"))
        assertNull(store.value)
    }

    @Test fun `denial and expiry are honest failures`() = runTest {
        server.enqueue(capabilities())
        server.enqueue(deviceCode())
        server.enqueue(
            MockResponse().setResponseCode(400).addHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"access_denied","message":"no"}}"""),
        )
        val denied = manager(this).signIn(server.url("/").toString()) { }
        assertTrue(denied is LiveLoginResult.Failure)
        assertTrue((denied as LiveLoginResult.Failure).reauthenticationRequired)
        assertNull(store.value)
    }

    @Test fun `a failed principal lookup does not claim a session`() = runTest {
        server.enqueue(capabilities())
        server.enqueue(deviceCode())
        server.enqueue(deviceToken(expiresIn = 600))
        server.enqueue(MockResponse().setResponseCode(500))
        val manager = manager(this)
        val result = manager.signIn(server.url("/").toString()) { }
        assertTrue(result is LiveLoginResult.Failure)
        assertNull(store.value)
        assertNull(accounts.current())
    }

    @Test fun `a 403 does not rotate credentials or sign the account out`() = runTest {
        seedDeviceCredential()
        server.enqueue(
            MockResponse().setResponseCode(403).addHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"forbidden","message":"scope listener.write is required"}}"""),
        )
        val manager = manager(this)
        var forbidden = false
        try {
            manager.authorized { origin, token -> api.setRating(origin, token, "track-1", 5) }
        } catch (_: ForbiddenApiException) {
            forbidden = true
        }
        assertTrue(forbidden)
        assertNotNull(store.value)
        assertEquals(0, cleared)
    }

    @Test fun `a rejected device credential requires reauthentication without a refresh attempt`() = runTest {
        seedDeviceCredential()
        server.enqueue(
            MockResponse().setResponseCode(401).addHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"unauthenticated","message":"unknown bearer credential"}}"""),
        )
        val manager = manager(this)
        var required = false
        try {
            manager.authorized { origin, token -> api.releases(origin, token, 25) }
        } catch (_: ReauthenticationRequiredException) {
            required = true
        }
        assertTrue(required)
        assertNull(store.value)
        assertEquals(1, server.requestCount)
    }

    @Test fun `a rotating session credential recovers one 401 and replays once`() = runTest {
        seedSessionCredential()
        val rotator = CredentialRotator {
            RotationResult.Accepted("rotated", now + 900_000, now + 9_000_000)
        }
        server.enqueue(
            MockResponse().setResponseCode(401).addHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"unauthenticated","message":"expired"}}"""),
        )
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
            .setBody("""{"items":[],"nextCursor":null}"""))
        val manager = manager(this, rotator)
        val page = manager.authorized { origin, token -> api.releases(origin, token, 25) }
        assertTrue(page.items.isEmpty())
        assertEquals("rotated", store.value?.credential?.accessToken)
        assertEquals(2, server.requestCount)
        val replayed = server.takeRequest(5, TimeUnit.SECONDS)!!
        val retried = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("Bearer old-session", replayed.getHeader("Authorization"))
        assertEquals("Bearer rotated", retried.getHeader("Authorization"))
    }

    @Test fun `the published play policy and page bound are read with the active credential`() = runTest {
        seedDeviceCredential()
        server.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {"apiVersion":"v1","serverVersion":"1.1.0","authentication":["bearer"],
                     "maxPageSize":100,"rangeStreaming":true,"streamValidator":"sha256",
                     "playPolicyRevision":7,"playMinimumPlayedMs":45000,
                     "playMinimumFractionBasisPoints":4000}
                    """,
                ),
        )
        val manager = manager(this)
        val snapshot = manager.refreshServerPolicy().getOrThrow()
        assertEquals(7, snapshot.playPolicy.revision)
        assertEquals(45_000L, snapshot.playPolicy.minimumPlayedMs)
        assertEquals(4_000, snapshot.playPolicy.minimumFractionBasisPoints)
        assertEquals(100, snapshot.maxPageSize)
        assertEquals(25, snapshot.defaultPageSize)
        assertEquals("v1", snapshot.apiVersion)
        assertEquals("1.1.0", snapshot.serverVersion)
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/capabilities", request.path)
        assertEquals("Bearer device-token", request.getHeader("Authorization"))
    }

    @Test fun `server-configured page bounds are applied to the signed-in account`() = runTest {
        seedDeviceCredential()
        server.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {"apiVersion":"v1","serverVersion":"1.20.2","authentication":["bearer"],
                     "defaultPageSize":10,"maxPageSize":10,"rangeStreaming":true,
                     "streamValidator":"sha256","playPolicyRevision":1,
                     "playMinimumPlayedMs":30000,"playMinimumFractionBasisPoints":5000}
                    """,
                ),
        )
        val manager = manager(this)
        val snapshot = manager.refreshServerPolicy().getOrThrow()
        val account = AccountScope(originId(), "account-1")

        assertEquals(10, snapshot.defaultPageSize)
        assertEquals(10, snapshot.maxPageSize)
        assertEquals(10, manager.pageLimits(account).limit(25))
        assertEquals(7, manager.pageLimits(account).limit(7))
        assertEquals(
            100,
            manager.pageLimits(AccountScope(originId(), "other-account")).limit(100),
        )
    }

    @Test fun `dynamic playlist capability is exposed only when the server publishes it`() = runTest {
        seedDeviceCredential()
        server.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {"apiVersion":"v1","serverVersion":"1.9.0","authentication":["bearer"],
                     "maxPageSize":100,"rangeStreaming":true,"streamValidator":"sha256",
                     "playPolicyRevision":1,"playMinimumPlayedMs":30000,
                     "playMinimumFractionBasisPoints":5000,
                     "dynamicPlaylists":{"definitionSchemaVersion":"melodee-dynamic-playlist/1",
                       "snapshotSchemaVersion":"melodee-playlist-snapshot/1",
                       "supportedOrders":["random"],"maxTracks":100,"maxPageSize":100,
                       "evaluationTtlSeconds":60}}
                    """,
                ),
        )
        val manager = manager(this)
        assertTrue(manager.refreshServerPolicy().getOrThrow().dynamicPlaylists)

        server.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {"apiVersion":"v1","serverVersion":"1.6.0","authentication":["bearer"],
                     "maxPageSize":100,"rangeStreaming":true,"streamValidator":"sha256",
                     "playPolicyRevision":1,"playMinimumPlayedMs":30000,
                     "playMinimumFractionBasisPoints":5000}
                    """,
                ),
        )
        assertFalse(manager.refreshServerPolicy().getOrThrow().dynamicPlaylists)
    }

    @Test fun `logout revokes the automation credential and clears local state`() = runTest {
        seedDeviceCredential()
        server.enqueue(MockResponse().setResponseCode(204))
        val manager = manager(this)
        manager.logout()
        assertNull(store.value)
        assertNull(accounts.current())
        assertTrue(cleared >= 1)
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("DELETE", request.method)
        assertEquals("/api/v1/auth/automation-tokens/self", request.path)
        assertEquals("Bearer device-token", request.getHeader("Authorization"))
    }

    @Test fun `the last successful server is remembered across logout`() = runTest {
        seedDeviceCredential()
        server.enqueue(MockResponse().setResponseCode(204))
        val manager = manager(this)
        accounts.saveLastServer(originId())
        val remembered = accounts.lastServerValue
        manager.logout()
        assertEquals(remembered, accounts.lastServerValue)
    }

    private suspend fun seedDeviceCredential() {
        store.value = StoredCredential(
            Credential(
                account = AccountScope(originId(), "account-1"),
                kind = CredentialKind.DEVICE,
                accessToken = "device-token",
                expiresAtMillis = now + 1_000_000,
                scopes = listOf("catalog.read"),
            ),
        )
        accounts.save(LiveAccount(originId(), "account-1", "Listener"))
    }

    private suspend fun seedSessionCredential() {
        store.value = StoredCredential(
            Credential(
                account = AccountScope(originId(), "account-1"),
                kind = CredentialKind.SESSION,
                accessToken = "old-session",
                expiresAtMillis = now + 900_000,
                rotateAtMillis = now + 900_000,
                sessionExpiresAtMillis = now + 9_000_000,
            ),
        )
        accounts.save(LiveAccount(originId(), "account-1", "Listener"))
    }

    private fun originId(): String =
        OriginPolicy.normalize(server.url("/").toString(), allowInsecureLoopback = true).getOrThrow().id

    private fun capabilities() = json("""
        {"magicLink":{"enabled":false},"recovery":{"enabled":false},
         "passkey":{"enabled":false},"google":{"enabled":false},
         "browserSessions":true,"bootstrap":"complete"}
    """)

    private fun deviceCode() = json("""
        {"deviceCode":"device-1","userCode":"ABCD-EFGH",
         "verificationUri":"${server.url("/").toString().trimEnd('/')}/auth/device",
         "expiresIn":600,"interval":5}
    """)

    private fun deviceToken(expiresIn: Long) = json("""
        {"accessToken":"issued-token","tokenType":"Bearer","expiresIn":$expiresIn,
         "scopes":["catalog.read","playback.report"]}
    """)

    private fun principal() = json("""
        {"accountId":"account-1","displayName":"Listener","status":"active",
         "capabilities":[],"automationScopes":["catalog.read","playback.report"],
         "authenticatedAtMillis":null}
    """)

    private fun json(body: String, status: Int = 200) = MockResponse()
        .setResponseCode(status)
        .addHeader("Content-Type", "application/json")
        .setBody(body.trimIndent())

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
        var lastServerValue: String? = null
        override suspend fun lastServer(): String? = lastServerValue ?: state.value?.serverId
        override suspend fun saveLastServer(serverId: String) { lastServerValue = serverId }
        override suspend fun saveCredentialMetadata(metadata: CredentialMetadata) {
            this.metadata = metadata
        }
        override suspend fun credentialMetadata(): CredentialMetadata = metadata
    }
}
