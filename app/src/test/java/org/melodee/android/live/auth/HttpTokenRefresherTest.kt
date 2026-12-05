package org.melodee.android.live.auth

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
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
import org.melodee.core.auth.AccountScope
import org.melodee.core.auth.Credential
import org.melodee.core.auth.CredentialKind
import org.melodee.core.auth.ReauthenticationReason
import org.melodee.core.auth.RotationResult

class HttpTokenRefresherTest {
    private lateinit var server: MockWebServer
    private lateinit var originId: String
    private lateinit var refresher: HttpTokenRefresher

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        val origin = OriginPolicy.normalize(server.url("/").toString(), allowInsecureLoopback = true).getOrThrow()
        originId = origin.id
        refresher = HttpTokenRefresher(
            api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()),
            allowInsecureLoopback = true,
        )
    }

    @After fun tearDown() {
        server.shutdown()
    }

    private fun session() = Credential(
        account = AccountScope(originId, "account-1"),
        kind = CredentialKind.SESSION,
        accessToken = "current",
        expiresAtMillis = 1_000,
        rotateAtMillis = 1_000,
        sessionExpiresAtMillis = 9_000,
    )

    private fun device() = Credential(
        account = AccountScope(originId, "account-1"),
        kind = CredentialKind.DEVICE,
        accessToken = "device",
        expiresAtMillis = 1_000_000,
        scopes = listOf("catalog.read"),
    )

    @Test fun `a successful rotation returns the replacement and its real deadlines`() = runTest {
        server.enqueue(json("""
            {"accessToken":"rotated","tokenType":"Bearer","expiresAtMillis":1000,
             "rotateAtMillis":1000,"sessionExpiresAtMillis":9000,"accountId":"account-1"}
        """))
        val result = refresher.rotate(session())
        assertTrue(result is RotationResult.Accepted)
        result as RotationResult.Accepted
        assertEquals("rotated", result.accessToken)
        assertEquals(1000, result.rotateAtMillis)
        assertEquals(9000, result.sessionExpiresAtMillis)
        assertEquals("/api/v1/auth/refresh", server.takeRequest(5, TimeUnit.SECONDS)!!.path)
    }

    @Test fun `a definitive 401 is a rejection and never retried`() = runTest {
        server.enqueue(json("""{"error":{"code":"unauthenticated","message":"the session is no longer valid"}}""", 401))
        val result = refresher.rotate(session())
        assertTrue(result is RotationResult.Rejected)
        assertTrue((result as RotationResult.Rejected).reason == ReauthenticationReason.REVOKED)
        assertEquals(1, server.requestCount)
    }

    @Test fun `a 429 is retryable`() = runTest {
        server.enqueue(json("""{"error":{"code":"auth_requests_limited","message":"slow down"}}""", 429))
        assertTrue(refresher.rotate(session()) is RotationResult.Retryable)
    }

    @Test fun `a 5xx may already have rotated and is unknown`() = runTest {
        server.enqueue(json("""{"error":{"code":"internal","message":"boom"}}""", 503))
        assertTrue(refresher.rotate(session()) is RotationResult.OutcomeUnknown)
    }

    @Test fun `a credential for another account is never installed`() = runTest {
        server.enqueue(json("""
            {"accessToken":"rotated","tokenType":"Bearer","expiresAtMillis":1000,
             "rotateAtMillis":1000,"sessionExpiresAtMillis":9000,"accountId":"other-account"}
        """))
        assertTrue(refresher.rotate(session()) is RotationResult.OutcomeUnknown)
    }

    @Test fun `device credentials are refused before any network call`() = runTest {
        var failed = false
        try {
            refresher.rotate(device())
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
        assertEquals(0, server.requestCount)
    }

    @Test fun `a pre-send connection failure is retryable`() = runTest {
        server.shutdown()
        // No request bytes reached the server, so the old rotating credential cannot
        // have been consumed and a later retry is safe.
        assertTrue(refresher.rotate(session()) is RotationResult.Retryable)
        assertEquals(0, server.requestCount)
    }

    private fun json(body: String, status: Int = 200) = MockResponse()
        .setResponseCode(status)
        .addHeader("Content-Type", "application/json")
        .setBody(body.trimIndent())
}
