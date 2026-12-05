package org.melodee.core.auth

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionCoordinatorTest {
    private val account = AccountScope("https://music.example", "user-1")

    private fun deviceCredential(
        token: String = "device-token",
        expiresAtMillis: Long = 10_000L,
        scopes: List<String> = listOf("catalog.read"),
    ) = Credential(
        account = account,
        kind = CredentialKind.DEVICE,
        accessToken = token,
        expiresAtMillis = expiresAtMillis,
        scopes = scopes,
    )

    private fun sessionCredential(
        token: String = "session-token",
        rotateAtMillis: Long = 1_000L,
        sessionExpiresAtMillis: Long = 100_000L,
    ) = Credential(
        account = account,
        kind = CredentialKind.SESSION,
        accessToken = token,
        expiresAtMillis = rotateAtMillis,
        rotateAtMillis = rotateAtMillis,
        sessionExpiresAtMillis = sessionExpiresAtMillis,
    )

    private class MemoryStore(var value: StoredCredential? = null) : SessionStore {
        var writes = 0
        var failReads = false
        var failWrites = false
        override suspend fun read(): StoredCredential? {
            if (failReads) throw IllegalStateException("storage unavailable")
            return value
        }

        override suspend fun write(session: StoredCredential?) {
            if (failWrites) throw IllegalStateException("storage unavailable")
            writes++
            value = session
        }
    }

    private class FakeRotator(var result: RotationResult) : CredentialRotator {
        var calls = 0
        var lastCredential: Credential? = null
        override suspend fun rotate(credential: Credential): RotationResult {
            calls++
            lastCredential = credential
            return result
        }
    }

    @Test
    fun `device credential is used without any renewal call`() = runTest {
        var now = 1_000L
        val store = MemoryStore(StoredCredential(deviceCredential(expiresAtMillis = 500_000)))
        val rotator = FakeRotator(RotationResult.Rejected(ReauthenticationReason.REVOKED))
        val coordinator = SessionCoordinator(store, rotator, backgroundScope, nowMillis = { now })

        val first = coordinator.accessToken()
        now = 400_000
        val later = coordinator.accessToken()

        assertEquals("device-token", (first as AccessResult.Available).accessToken)
        assertEquals("device-token", (later as AccessResult.Available).accessToken)
        assertEquals(0, rotator.calls)
        assertEquals(AuthenticationState.READY, coordinator.state.value)
    }

    @Test
    fun `device credential expiry produces reauthentication and clears storage`() = runTest {
        var now = 1_000L
        val store = MemoryStore(StoredCredential(deviceCredential(expiresAtMillis = 2_000)))
        val coordinator = SessionCoordinator(store, FakeRotator(RotationResult.OutcomeUnknown), backgroundScope, nowMillis = { now })

        now = 5_000
        val result = coordinator.accessToken()
        assertTrue(result is AccessResult.Reauthenticate)
        assertEquals(ReauthenticationReason.CREDENTIAL_EXPIRED, (result as AccessResult.Reauthenticate).reason)
        assertNull(store.value)
        assertEquals(AuthenticationState.REAUTHENTICATION_REQUIRED, coordinator.state.value)
    }

    @Test
    fun `a rejected device credential is not renewed`() = runTest {
        val store = MemoryStore(StoredCredential(deviceCredential()))
        val rotator = FakeRotator(RotationResult.Accepted("new", 2_000, 3_000))
        val coordinator = SessionCoordinator(store, rotator, backgroundScope, nowMillis = { 1_000L })

        val result = coordinator.accessToken(rejectedAccessToken = "device-token")
        assertTrue(result is AccessResult.Reauthenticate)
        assertEquals(0, rotator.calls)
        assertNull(store.value)
    }

    @Test
    fun `a late 401 for an old token reuses the installed newer credential`() = runTest {
        var now = 1_000L
        val store = MemoryStore(
            StoredCredential(sessionCredential(token = "token-2", rotateAtMillis = 500_000)),
        )
        val rotator = FakeRotator(RotationResult.Accepted("token-3", 600_000, 900_000))
        val coordinator = SessionCoordinator(store, rotator, backgroundScope, nowMillis = { now })

        val result = coordinator.accessToken(rejectedAccessToken = "token-1")
        assertEquals("token-2", (result as AccessResult.Available).accessToken)
        assertEquals(0, rotator.calls)
    }

    @Test
    fun `session rotates inside the safety margin and installs the replacement atomically`() = runTest {
        var now = 1_000L
        val store = MemoryStore(
            StoredCredential(sessionCredential(rotateAtMillis = 200_000, sessionExpiresAtMillis = 5_000_000)),
        )
        val rotator = FakeRotator(RotationResult.Accepted("rotated", 500_000, 900_000))
        val coordinator = SessionCoordinator(
            store, rotator, backgroundScope, nowMillis = { now }, rotationMarginMillis = 60_000,
        )

        val first = coordinator.accessToken()
        assertEquals("session-token", (first as AccessResult.Available).accessToken)
        assertEquals(0, rotator.calls)

        now = 150_000 // inside the 60 s margin
        val rotated = coordinator.accessToken()
        assertEquals("rotated", (rotated as AccessResult.Available).accessToken)
        assertEquals(1, rotator.calls)
        assertEquals("rotated", store.value?.credential?.accessToken)
        assertEquals(PersistedCredentialState.READY, store.value?.rotationState)
        assertEquals(1L, store.value?.credential?.generation)
    }

    @Test
    fun `concurrent callers share exactly one rotation`() = runTest {
        var now = 1_000L
        val store = MemoryStore(StoredCredential(sessionCredential(rotateAtMillis = 2_000)))
        val rotator = FakeRotator(RotationResult.Accepted("rotated", 500_000, 900_000))
        val coordinator = SessionCoordinator(store, rotator, backgroundScope, nowMillis = { now })

        now = 1_900
        val results = List(8) { coordinator.accessToken() }
        assertTrue(results.all { it is AccessResult.Available && it.accessToken == "rotated" })
        assertEquals(1, rotator.calls)
        assertEquals(1L, store.value?.credential?.generation)
    }

    @Test
    fun `an unknown rotation outcome is persisted and never silently replayed`() = runTest {
        var now = 1_000L
        val store = MemoryStore(StoredCredential(sessionCredential(rotateAtMillis = 2_000)))
        val rotator = FakeRotator(RotationResult.OutcomeUnknown)
        val coordinator = SessionCoordinator(store, rotator, backgroundScope, nowMillis = { now })

        now = 1_900
        val first = coordinator.accessToken()
        assertTrue(first is AccessResult.RotationOutcomeUnknown)
        assertEquals(PersistedCredentialState.OUTCOME_UNKNOWN, store.value?.rotationState)
        assertEquals(AuthenticationState.ROTATION_OUTCOME_UNKNOWN, coordinator.state.value)

        // A second caller must not dispatch another exchange with the same credential.
        val second = coordinator.accessToken()
        assertEquals(first, second)
        assertEquals(1, rotator.calls)
    }

    @Test
    fun `a restored in-flight marker from process death is treated as unknown`() = runTest {
        val store = MemoryStore(
            StoredCredential(
                sessionCredential(rotateAtMillis = 2_000),
                rotationState = PersistedCredentialState.IN_FLIGHT,
            ),
        )
        val rotator = FakeRotator(RotationResult.Accepted("rotated", 500_000, 900_000))
        val coordinator = SessionCoordinator(store, rotator, backgroundScope, nowMillis = { 1_000L })

        val result = coordinator.accessToken()
        assertTrue(result is AccessResult.RotationOutcomeUnknown)
        assertEquals(0, rotator.calls)
    }

    @Test
    fun `a definitively rejected rotation signs the account out`() = runTest {
        var now = 1_000L
        val store = MemoryStore(StoredCredential(sessionCredential(rotateAtMillis = 2_000)))
        val rotator = FakeRotator(RotationResult.Rejected(ReauthenticationReason.REVOKED))
        val coordinator = SessionCoordinator(store, rotator, backgroundScope, nowMillis = { now })

        now = 1_900
        val result = coordinator.accessToken()
        assertEquals(ReauthenticationReason.REVOKED, (result as AccessResult.Reauthenticate).reason)
        assertNull(store.value)
        assertEquals(AuthenticationState.REAUTHENTICATION_REQUIRED, coordinator.state.value)
    }

    @Test
    fun `a retryable rotation keeps a still-valid credential and backs off`() = runTest {
        var now = 1_000L
        val store = MemoryStore(StoredCredential(sessionCredential(rotateAtMillis = 2_000, sessionExpiresAtMillis = 900_000)))
        val rotator = FakeRotator(RotationResult.Retryable(5_000))
        val coordinator = SessionCoordinator(store, rotator, backgroundScope, nowMillis = { now })

        now = 1_900
        val result = coordinator.accessToken()
        assertEquals("session-token", (result as AccessResult.Available).accessToken)
        assertEquals(PersistedCredentialState.READY, store.value?.rotationState)
        assertEquals(AuthenticationState.TEMPORARILY_UNAVAILABLE, coordinator.state.value)

        // Before the backoff expires the caller is told when to retry rather than
        // rotating again immediately.
        val immediate = coordinator.accessToken(rejectedAccessToken = "session-token")
        assertTrue(immediate is AccessResult.RetryLater)
        assertEquals(1, rotator.calls)
    }

    @Test
    fun `a rotation that returns a stale deadline is treated as unknown`() = runTest {
        var now = 1_000L
        val store = MemoryStore(StoredCredential(sessionCredential(rotateAtMillis = 2_000)))
        val rotator = FakeRotator(RotationResult.Accepted("rotated", rotateAtMillis = 500, sessionExpiresAtMillis = 900_000))
        val coordinator = SessionCoordinator(store, rotator, backgroundScope, nowMillis = { now })

        now = 1_900
        val result = coordinator.accessToken()
        assertTrue(result is AccessResult.RotationOutcomeUnknown)
        assertEquals(PersistedCredentialState.OUTCOME_UNKNOWN, store.value?.rotationState)
    }

    @Test
    fun `storage read failure is reported and never guessed`() = runTest {
        val store = MemoryStore().apply { failReads = true }
        val coordinator = SessionCoordinator(store, FakeRotator(RotationResult.OutcomeUnknown), backgroundScope)
        assertEquals(AccessResult.StorageUnavailable, coordinator.accessToken())
    }

    @Test
    fun `establish and logout replace the whole record`() = runTest {
        val store = MemoryStore()
        val coordinator = SessionCoordinator(store, FakeRotator(RotationResult.OutcomeUnknown), backgroundScope, nowMillis = { 1_000L })

        coordinator.establish(deviceCredential())
        assertEquals(AuthenticationState.READY, coordinator.state.value)
        assertNotNull(store.value)

        val previous = coordinator.logout()
        assertEquals("device-token", previous?.accessToken)
        assertNull(store.value)
        assertEquals(AuthenticationState.SIGNED_OUT, coordinator.state.value)
        assertTrue(coordinator.accessToken() is AccessResult.SignedOut)
    }

    @Test
    fun `device credentials expose their granted scopes and expiry`() = runTest {
        val store = MemoryStore(StoredCredential(deviceCredential(scopes = listOf("catalog.read", "playback.report"))))
        val coordinator = SessionCoordinator(store, FakeRotator(RotationResult.OutcomeUnknown), backgroundScope, nowMillis = { 1_000L })
        val snapshot = coordinator.snapshot()
        assertNotNull(snapshot)
        assertEquals(CredentialKind.DEVICE, snapshot!!.kind)
        assertEquals(listOf("catalog.read", "playback.report"), snapshot.scopes)
        assertFalse(snapshot.renewable)
    }
}
