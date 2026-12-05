package org.melodee.core.auth

/**
 * Stable (server, account) identity. Never contains a token, e-mail or URL.
 */
data class AccountScope(val serverId: String, val accountId: String) {
    init { require(serverId.isNotBlank() && accountId.isNotBlank()) }
}

/**
 * How a Melodee credential is allowed to be renewed.
 *
 * The current server publishes two deliberately different native credential
 * families:
 *
 * - [SESSION] is an opaque interactive session credential. One value is both the
 *   bearer and the next refresh credential; the server rotates it at
 *   `rotateAtMillis` and enforces a hard `sessionExpiresAtMillis` family limit.
 *   `POST /api/v1/auth/refresh` is the only renewal call.
 * - [DEVICE] is a scoped automation credential minted by the device
 *   authorization grant. It has an absolute expiry and is explicitly **not
 *   eligible** for `/api/v1/auth/refresh`. Nothing in the client may fabricate a
 *   renewal for it.
 *
 * Modeling the distinction explicitly is what keeps the coordinator honest: a
 * device credential can never enter the rotating-refresh path.
 */
enum class CredentialKind {
    /** Interactive server session: rotates before `rotateAtMillis`. */
    SESSION,

    /** Device-authorization automation credential: absolute expiry, no rotation. */
    DEVICE,
}

/**
 * One persisted credential. Access and renewal material are one atomic record,
 * never separate writes, so a process death cannot expose a half-written pair.
 */
data class Credential(
    val account: AccountScope,
    val kind: CredentialKind,
    val accessToken: String,
    /** Absolute expiry of [accessToken]. The server's value; never estimated locally. */
    val expiresAtMillis: Long,
    /** Rotation deadline for [CredentialKind.SESSION]; `null` for device credentials. */
    val rotateAtMillis: Long? = null,
    /** Absolute session-family expiry for [CredentialKind.SESSION]; `null` otherwise. */
    val sessionExpiresAtMillis: Long? = null,
    /** Scopes granted to a device credential, as reported by the server. */
    val scopes: List<String> = emptyList(),
    val generation: Long = 0,
) {
    init {
        require(accessToken.isNotBlank())
        require(expiresAtMillis > 0 && generation >= 0)
        when (kind) {
            CredentialKind.DEVICE -> {
                require(rotateAtMillis == null) { "A device credential cannot rotate" }
                require(sessionExpiresAtMillis == null)
            }
            CredentialKind.SESSION -> {
                require(rotateAtMillis != null && rotateAtMillis > 0)
                require(sessionExpiresAtMillis != null && sessionExpiresAtMillis > 0)
            }
        }
    }

    val renewable: Boolean get() = kind == CredentialKind.SESSION

    /** True when the server reported that this credential may no longer be used. */
    fun isExpiredAt(nowMillis: Long): Boolean =
        nowMillis >= expiresAtMillis ||
            (sessionExpiresAtMillis?.let { nowMillis >= it } == true)

    override fun toString(): String =
        "Credential(account=$account, kind=$kind, credentials=<redacted>, generation=$generation, expiresAtMillis=$expiresAtMillis)"
}

/**
 * Durability marker for a possible server-side rotation.
 *
 * `IN_FLIGHT` is written **before** the refresh request is dispatched. If it is
 * found after a process death, the server may already have rotated and the old
 * credential must never be retried.
 */
enum class PersistedCredentialState { READY, IN_FLIGHT, OUTCOME_UNKNOWN }

data class StoredCredential(
    val credential: Credential,
    val rotationState: PersistedCredentialState = PersistedCredentialState.READY,
)

/**
 * Implement with Keystore-backed encryption and atomic whole-record replacement.
 */
interface SessionStore {
    suspend fun read(): StoredCredential?
    suspend fun write(session: StoredCredential?)
}

enum class AuthenticationState {
    SIGNED_OUT,
    READY,
    ROTATING,
    TEMPORARILY_UNAVAILABLE,
    ROTATION_OUTCOME_UNKNOWN,
    REAUTHENTICATION_REQUIRED,
}

enum class ReauthenticationReason {
    /** The rotating credential expired or its family reached the absolute limit. */
    ROTATION_EXPIRED,
    /** The server rejected the credential as revoked, replayed or unknown. */
    REVOKED,
    /** The device credential reached its absolute expiry. */
    CREDENTIAL_EXPIRED,
    /** The account is disabled or unavailable on the server. */
    ACCOUNT_DISABLED,
}

/** Outcome of one rotating-exchange attempt. Only used by [CredentialKind.SESSION]. */
sealed interface RotationResult {
    data class Accepted(
        val accessToken: String,
        val rotateAtMillis: Long,
        val sessionExpiresAtMillis: Long,
    ) : RotationResult {
        override fun toString() = "RotationResult.Accepted(credentials=<redacted>)"
    }

    /** Only when the transport knows the server did NOT apply rotation. */
    data class Retryable(val retryAfterMillis: Long = 5_000) : RotationResult

    data class Rejected(val reason: ReauthenticationReason) : RotationResult

    /** Includes response loss/timeouts where the server may already have rotated. */
    data object OutcomeUnknown : RotationResult
}

fun interface CredentialRotator {
    suspend fun rotate(credential: Credential): RotationResult
}

sealed interface AccessResult {
    data class Available(
        val accessToken: String,
        val expiresAtMillis: Long,
        val generation: Long,
    ) : AccessResult {
        override fun toString() = "AccessResult.Available(token=<redacted>, generation=$generation)"
    }

    data object SignedOut : AccessResult
    data class RetryLater(val retryAtMillis: Long) : AccessResult
    data class Reauthenticate(val reason: ReauthenticationReason?) : AccessResult

    /** A rotating exchange may have succeeded; the old credential must not be reused. */
    data object RotationOutcomeUnknown : AccessResult
    data object StorageUnavailable : AccessResult
    data object SessionChanged : AccessResult
}
