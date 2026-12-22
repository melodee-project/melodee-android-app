package org.melodee.android.live.cache

import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.auth.AccountMetadataStore
import org.melodee.android.live.auth.CredentialMetadata
import org.melodee.android.live.auth.LiveAccount
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.core.auth.AccountScope
import org.melodee.core.auth.AuthenticationState
import org.melodee.core.auth.Credential
import org.melodee.core.auth.CredentialKind
import org.melodee.core.auth.CredentialRotator
import org.melodee.core.auth.RotationResult
import org.melodee.core.auth.SessionStore
import org.melodee.core.auth.StoredCredential
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MelodeeStreamDataSourceTest {
    private val account = AccountScope("https://music.example", "account-1")
    private var now = 1_000L
    private val store = MemorySessionStore()
    private val accounts = MemoryAccountStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var rotationCalls = 0

    private fun identity() = StreamIdentity(
        serverId = "https://music.example",
        accountId = "account-1",
        trackId = "track-1",
        assetId = "asset-1",
        assetDigest = "digest-1",
        format = "flac",
    )

    private fun dataSpec() = DataSpec.Builder()
        .setUri(identity().mediaUri())
        .build()

    private fun manager(rotator: CredentialRotator = CredentialRotator {
        rotationCalls++
        RotationResult.Accepted("rotated", now + 1_800_000, now + 9_000_000)
    }) = LiveSessionManager(
        api = MelodeeApi(OkHttpClient()),
        store = store,
        accountStore = accounts,
        scope = scope,
        allowInsecureLoopback = true,
        rotator = rotator,
        nowMillis = { now },
    )

    private fun deviceCredential() {
        store.value = StoredCredential(
            Credential(
                account = account,
                kind = CredentialKind.DEVICE,
                accessToken = "device-token",
                expiresAtMillis = now + 1_000_000,
                scopes = listOf("catalog.read"),
            ),
        )
    }

    private fun sessionCredential() {
        store.value = StoredCredential(
            Credential(
                account = account,
                kind = CredentialKind.SESSION,
                accessToken = "old-session",
                expiresAtMillis = now + 900_000,
                rotateAtMillis = now + 900_000,
                sessionExpiresAtMillis = now + 9_000_000,
            ),
        )
    }

    @Test
    fun `401 on a device credential requires reauthentication without a retry`() {
        deviceCredential()
        val upstream = FakeUpstream(401)
        val session = manager()
        val source = MelodeeStreamDataSource(
            upstream, session, MelodeeApi(OkHttpClient()), true, StreamValidators(),
        )

        val error = assertThrows(IOException::class.java) { source.open(dataSpec()) }

        assertTrue(error.message.orEmpty().contains("Sign in to stream this track"))
        assertEquals(AuthenticationState.REAUTHENTICATION_REQUIRED, session.authState.value)
        assertEquals(1, upstream.requests.size)
        assertEquals(0, rotationCalls)
        assertNull(store.value)
    }

    @Test
    fun `explicit presence clients do not let stream requests replace Now Playing`() {
        deviceCredential()
        val upstream = FakeUpstream(null)
        val source = MelodeeStreamDataSource(
            upstream = upstream,
            session = manager(),
            api = MelodeeApi(OkHttpClient()),
            allowInsecureLoopback = true,
            validators = StreamValidators(),
            explicitPresence = { true },
        )

        source.open(dataSpec())

        assertEquals(
            "explicit",
            upstream.requests.single().httpRequestHeaders["X-Melodee-Presence"],
        )
    }

    @Test
    fun `legacy clients keep stream-derived presence`() {
        deviceCredential()
        val upstream = FakeUpstream(null)
        val source = MelodeeStreamDataSource(
            upstream = upstream,
            session = manager(),
            api = MelodeeApi(OkHttpClient()),
            allowInsecureLoopback = true,
            validators = StreamValidators(),
        )

        source.open(dataSpec())

        assertNull(upstream.requests.single().httpRequestHeaders["X-Melodee-Presence"])
    }

    @Test
    fun `401 on a session credential rotates once and retries with the new bearer`() {
        sessionCredential()
        val upstream = FakeUpstream(401, null)
        val session = manager()
        val source = MelodeeStreamDataSource(
            upstream, session, MelodeeApi(OkHttpClient()), true, StreamValidators(),
        )

        val length = source.open(dataSpec())

        assertEquals(72L, length)
        assertEquals(2, upstream.requests.size)
        assertEquals(
            "Bearer old-session",
            upstream.requests[0].httpRequestHeaders["Authorization"],
        )
        assertEquals(
            "Bearer rotated",
            upstream.requests[1].httpRequestHeaders["Authorization"],
        )
        assertEquals(1, rotationCalls)
        assertEquals("rotated", store.value?.credential?.accessToken)
        assertEquals(1, upstream.closed)
        assertEquals(AuthenticationState.READY, session.authState.value)
    }

    @Test
    fun `403 does not rotate or retry`() {
        sessionCredential()
        val upstream = FakeUpstream(403)
        val session = manager()
        val source = MelodeeStreamDataSource(
            upstream, session, MelodeeApi(OkHttpClient()), true, StreamValidators(),
        )

        val error = assertThrows(IOException::class.java) { source.open(dataSpec()) }

        assertTrue(error is HttpDataSource.InvalidResponseCodeException)
        assertEquals(403, (error as HttpDataSource.InvalidResponseCodeException).responseCode)
        assertEquals(1, upstream.requests.size)
        assertEquals(0, rotationCalls)
        assertEquals("old-session", store.value?.credential?.accessToken)
        assertEquals(AuthenticationState.READY, session.authState.value)
    }

    @Test
    fun `416 still clears the validator and reports the asset change`() {
        deviceCredential()
        val upstream = FakeUpstream(416)
        val session = manager()
        val validators = StreamValidators()
        val changed = mutableListOf<StreamIdentity>()
        val source = MelodeeStreamDataSource(
            upstream, session, MelodeeApi(OkHttpClient()), true, validators,
            onAssetChanged = { changed += it },
        )

        val error = assertThrows(IOException::class.java) { source.open(dataSpec()) }

        assertTrue(error is AssetChangedException)
        assertEquals(listOf(identity()), changed)
        assertEquals(1, upstream.requests.size)
        assertEquals(0, rotationCalls)
    }

    private class FakeUpstream(vararg outcomes: Int?) : HttpDataSource {
        private val pending = ArrayDeque(outcomes.toList())
        val requests = mutableListOf<DataSpec>()
        var closed = 0

        override fun open(dataSpec: DataSpec): Long {
            requests += dataSpec
            check(pending.isNotEmpty()) { "unexpected extra open" }
            val code = pending.removeFirst()
            if (code != null) {
                throw HttpDataSource.InvalidResponseCodeException(
                    code,
                    "HTTP $code",
                    null,
                    emptyMap(),
                    dataSpec,
                    ByteArray(0),
                )
            }
            return 72L
        }

        override fun close() {
            closed++
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            throw UnsupportedOperationException("not used")

        override fun getUri(): Uri? = null

        override fun getResponseCode(): Int = 200

        override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun setRequestProperty(name: String, value: String) = Unit

        override fun clearRequestProperty(name: String) = Unit

        override fun clearAllRequestProperties() = Unit
    }

    private class MemorySessionStore(var value: StoredCredential? = null) : SessionStore {
        override suspend fun read(): StoredCredential? = value
        override suspend fun write(session: StoredCredential?) {
            value = session
        }
    }

    private class MemoryAccountStore : AccountMetadataStore {
        private val state = MutableStateFlow<LiveAccount?>(null)
        private var metadata = CredentialMetadata()
        override val accountFlow: Flow<LiveAccount?> = state
        override suspend fun current(): LiveAccount? = state.value
        override suspend fun save(metadata: LiveAccount) {
            state.value = metadata
        }

        override suspend fun clear() {
            state.value = null
        }

        override suspend fun lastServer(): String? = state.value?.serverId

        override suspend fun saveLastServer(serverId: String) = Unit

        override suspend fun saveCredentialMetadata(metadata: CredentialMetadata) {
            this.metadata = metadata
        }

        override suspend fun credentialMetadata(): CredentialMetadata = metadata
    }
}
