package org.melodee.android.artwork

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

class ArtworkAuthInterceptorTest {
    private val origin = OriginPolicy.normalize("https://music.example", false).getOrThrow()

    private class MemorySessionStore(var value: StoredCredential? = null) : SessionStore {
        override suspend fun read(): StoredCredential? = value
        override suspend fun write(session: StoredCredential?) { value = session }
    }

    private class MemoryAccountStore : AccountMetadataStore {
        private val state = MutableStateFlow<LiveAccount?>(LiveAccount("https://music.example", "account-1", "Listener"))
        override val accountFlow: Flow<LiveAccount?> = state
        override suspend fun current(): LiveAccount? = state.value
        override suspend fun save(metadata: LiveAccount) { state.value = metadata }
        override suspend fun clear() { state.value = null }
        override suspend fun lastServer(): String? = state.value?.serverId
        override suspend fun saveLastServer(serverId: String) = Unit
        override suspend fun saveCredentialMetadata(metadata: CredentialMetadata) = Unit
        override suspend fun credentialMetadata(): CredentialMetadata = CredentialMetadata()
    }

    private fun manager(scope: kotlinx.coroutines.CoroutineScope, store: SessionStore) = LiveSessionManager(
        api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()),
        store = store,
        accountStore = MemoryAccountStore(),
        scope = scope,
        allowInsecureLoopback = false,
        nowMillis = { 1_000L },
        sleep = { },
    )

    private fun execute(
        manager: LiveSessionManager,
        url: String,
        captured: MutableList<Request>,
    ): Response {
        val terminal = Interceptor { chain ->
            captured += chain.request()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("".toResponseBody(null))
                .build()
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(ArtworkAuthInterceptor(manager, allowInsecureLoopback = false))
            .addInterceptor(terminal)
            .build()
        return client.newCall(Request.Builder().url(url).build()).execute()
    }

    @Test fun `same-origin artwork receives the current credential`() = runTest {
        val store = MemorySessionStore(
            StoredCredential(
                Credential(
                    account = AccountScope("https://music.example", "account-1"),
                    kind = CredentialKind.DEVICE,
                    accessToken = "art-token",
                    expiresAtMillis = 999_999,
                ),
            ),
        )
        val captured = mutableListOf<Request>()
        execute(manager(this, store), origin.api("api/v1/artworks/playlist/p-1").toString(), captured)
        assertEquals("Bearer art-token", captured.single().header("Authorization"))
    }

    @Test fun `same-origin profile avatar with revision query receives the current credential`() = runTest {
        val store = MemorySessionStore(
            StoredCredential(
                Credential(
                    account = AccountScope("https://music.example", "account-1"),
                    kind = CredentialKind.DEVICE,
                    accessToken = "art-token",
                    expiresAtMillis = 999_999,
                ),
            ),
        )
        val captured = mutableListOf<Request>()
        val url = origin.api("api/v1/profile/avatar")
            .newBuilder()
            .addQueryParameter("revision", "1")
            .build()
            .toString()
        execute(manager(this, store), url, captured)
        assertEquals("Bearer art-token", captured.single().header("Authorization"))
    }

    @Test fun `foreign hosts never receive the credential`() = runTest {
        val store = MemorySessionStore(
            StoredCredential(
                Credential(
                    account = AccountScope("https://music.example", "account-1"),
                    kind = CredentialKind.DEVICE,
                    accessToken = "art-token",
                    expiresAtMillis = 999_999,
                ),
            ),
        )
        val captured = mutableListOf<Request>()
        execute(manager(this, store), "https://cdn.example/api/v1/artworks/release/r-1", captured)
        assertNull(captured.single().header("Authorization"))
    }

    @Test fun `non-artwork requests are left untouched`() = runTest {
        val store = MemorySessionStore(
            StoredCredential(
                Credential(
                    account = AccountScope("https://music.example", "account-1"),
                    kind = CredentialKind.DEVICE,
                    accessToken = "art-token",
                    expiresAtMillis = 999_999,
                ),
            ),
        )
        val captured = mutableListOf<Request>()
        execute(manager(this, store), origin.api("api/v1/releases").toString(), captured)
        assertNull(captured.single().header("Authorization"))
    }

    @Test fun `artwork is still requested anonymously when no credential is available`() = runTest {
        val store = MemorySessionStore(null)
        val captured = mutableListOf<Request>()
        execute(manager(this, store), origin.api("api/v1/artworks/release/r-1").toString(), captured)
        assertNull(captured.single().header("Authorization"))
    }
}
