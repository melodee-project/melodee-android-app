package org.melodee.android.live.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.core.auth.AccountScope
import org.melodee.core.auth.Credential
import org.melodee.core.auth.CredentialKind
import org.melodee.core.auth.PersistedCredentialState
import org.melodee.core.auth.StoredCredential

@RunWith(AndroidJUnit4::class)
class KeystoreSessionStoreTest {
    private lateinit var context: Context
    private lateinit var store: KeystoreSessionStore
    private lateinit var file: File
    private val keyAlias = "melodee.test.session"
    private val fileName = "session-test.bin"

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        store = KeystoreSessionStore(context, keyAlias, fileName)
        file = File(context.noBackupFilesDir, fileName)
        store.deleteForTest()
    }

    @After fun tearDown() {
        store.deleteForTest()
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(keyAlias)
    }

    private fun device(token: String, generation: Long = 1): StoredCredential = StoredCredential(
        credential = Credential(
            account = AccountScope("https://music.example", "account-1"),
            kind = CredentialKind.DEVICE,
            accessToken = token,
            expiresAtMillis = 4_000_000_000_000,
            scopes = listOf("catalog.read", "playback.report"),
            generation = generation,
        ),
    )

    private fun session(token: String, generation: Long = 1): StoredCredential = StoredCredential(
        credential = Credential(
            account = AccountScope("https://music.example", "account-1"),
            kind = CredentialKind.SESSION,
            accessToken = token,
            expiresAtMillis = 1_000_000,
            rotateAtMillis = 1_000_000,
            sessionExpiresAtMillis = 9_000_000,
            generation = generation,
        ),
    )

    @Test fun encryptedRoundTripAndAtomicReplacement() = runBlocking {
        store.write(device("credential-one"))
        assertTrue(file.exists())
        assertFalse(file.readBytes().decodeToString().contains("credential-one"))
        assertEquals("credential-one", store.read()!!.credential.accessToken)

        store.write(device("credential-two", generation = 2))
        val restored = store.read()!!
        assertEquals("credential-two", restored.credential.accessToken)
        assertEquals(2, restored.credential.generation)
        assertEquals(PersistedCredentialState.READY, restored.rotationState)
    }

    @Test fun deviceCredentialKeepsItsScopesAndAbsoluteExpiry() = runBlocking {
        store.write(device("credential-one"))
        val restored = store.read()!!.credential
        assertEquals(CredentialKind.DEVICE, restored.kind)
        assertEquals(listOf("catalog.read", "playback.report"), restored.scopes)
        assertNull(restored.rotateAtMillis)
        assertFalse(restored.renewable)
    }

    @Test fun rotatingSessionKeepsItsDeadlines() = runBlocking {
        store.write(session("session-one"))
        val restored = store.read()!!.credential
        assertEquals(CredentialKind.SESSION, restored.kind)
        assertEquals(1_000_000L, restored.rotateAtMillis)
        assertEquals(9_000_000L, restored.sessionExpiresAtMillis)
        assertTrue(restored.renewable)
    }

    @Test fun pendingRotationMarkerSurvivesRoundTrip() = runBlocking {
        val pending = session("session-one").copy(rotationState = PersistedCredentialState.IN_FLIGHT)
        store.write(pending)
        assertEquals(PersistedCredentialState.IN_FLIGHT, store.read()!!.rotationState)
    }

    @Test fun clearDeletesCiphertext() = runBlocking {
        store.write(device("credential-one"))
        store.write(null)
        assertFalse(file.exists())
        assertNull(store.read())
    }

    @Test fun corruptCiphertextFailsClosedAndIsRemoved() = runBlocking {
        file.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7))
        assertNull(store.read())
        assertFalse(file.exists())
    }

    @Test fun anOldFormatRecordFailsClosedInsteadOfBeingMisread() = runBlocking {
        // The record format changed when the credential model split into rotating
        // sessions and absolute device credentials; an older file must be discarded.
        store.write(device("credential-one"))
        val bytes = file.readBytes()
        bytes[4] = 1 // pretend a v1 record
        file.writeBytes(bytes)
        assertNull(store.read())
        assertFalse(file.exists())
    }
}
