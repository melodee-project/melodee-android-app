package org.melodee.android.live.auth

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.liveAccountDataStore by preferencesDataStore(name = "melodee_live_account")

data class LiveAccount(
    val serverId: String,
    val accountId: String,
    val username: String,
)

/** Non-secret description of the credential backing [LiveAccount]. */
data class CredentialMetadata(
    val kind: String = "DEVICE",
    val scopes: Set<String> = emptySet(),
    val expiresAtMillis: Long = 0L,
)

interface AccountMetadataStore {
    val accountFlow: Flow<LiveAccount?>
    suspend fun current(): LiveAccount?
    suspend fun save(metadata: LiveAccount)
    suspend fun clear()
    suspend fun lastServer(): String?
    suspend fun saveLastServer(serverId: String)
    suspend fun saveCredentialMetadata(metadata: CredentialMetadata)
    suspend fun credentialMetadata(): CredentialMetadata
}

/**
 * App-private, non-secret account metadata for cold-start UI.
 *
 * Credentials never live here; only the Keystore-backed record holds the bearer.
 * The stored expiry is the server-reported value so the signed-in UI can warn
 * before a device credential ends without ever decoding an opaque token.
 */
class LiveAccountStore(private val context: Context) : AccountMetadataStore {
    private val server = stringPreferencesKey("server_id")
    private val account = stringPreferencesKey("account_id")
    private val username = stringPreferencesKey("username")
    private val lastServer = stringPreferencesKey("last_server")
    private val credentialKind = stringPreferencesKey("credential_kind")
    private val credentialScopes = stringSetPreferencesKey("credential_scopes")
    private val credentialExpiresAt = longPreferencesKey("credential_expires_at")

    override val accountFlow: Flow<LiveAccount?> = context.liveAccountDataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { values ->
            val serverId = values[server]
            val accountId = values[account]
            val name = values[username]
            if (serverId.isNullOrBlank() || accountId.isNullOrBlank() || name.isNullOrBlank()) null
            else LiveAccount(serverId, accountId, name)
        }

    override suspend fun current(): LiveAccount? = accountFlow.first()

    override suspend fun lastServer(): String? = context.liveAccountDataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .first()
        .let { values -> values[lastServer]?.takeIf(String::isNotBlank) ?: values[server] }

    override suspend fun saveLastServer(serverId: String) {
        context.liveAccountDataStore.edit { values -> values[lastServer] = serverId }
    }

    override suspend fun save(metadata: LiveAccount) {
        context.liveAccountDataStore.edit { values ->
            values[server] = metadata.serverId
            values[account] = metadata.accountId
            values[username] = metadata.username
        }
    }

    override suspend fun clear() {
        context.liveAccountDataStore.edit { values ->
            values.remove(server)
            values.remove(account)
            values.remove(username)
            values.remove(credentialKind)
            values.remove(credentialScopes)
            values.remove(credentialExpiresAt)
        }
    }

    override suspend fun saveCredentialMetadata(metadata: CredentialMetadata) {
        context.liveAccountDataStore.edit { values ->
            values[credentialKind] = metadata.kind
            values[credentialScopes] = metadata.scopes
            values[credentialExpiresAt] = metadata.expiresAtMillis
        }
    }

    override suspend fun credentialMetadata(): CredentialMetadata = context.liveAccountDataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .first()
        .let { values ->
            CredentialMetadata(
                kind = values[credentialKind] ?: "DEVICE",
                scopes = values[credentialScopes].orEmpty(),
                expiresAtMillis = values[credentialExpiresAt] ?: 0L,
            )
        }
}
