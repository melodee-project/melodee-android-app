package org.melodee.core.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One instance per application process, shared by UI, playback and background API clients.
 *
 * The supplied scope must outlive an individual screen/request. Cancelling one caller
 * does not cancel the shared rotation. No timers are created here: callers ask for a
 * credential before API work and the playback/service integration supplies the
 * lifecycle ownership.
 *
 * Two credential families are handled, exactly as the server publishes them:
 *
 * - [CredentialKind.SESSION] rotates through one single-flight exchange before
 *   `rotateAtMillis`, preserving the explicit unknown-outcome model (ADR-0009).
 * - [CredentialKind.DEVICE] never rotates. It is used until its absolute expiry and
 *   then produces an accurate reauthentication state. No network renewal is invented.
 */
class SessionCoordinator(
    private val store: SessionStore,
    private val rotator: CredentialRotator,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val rotationMarginMillis: Long = DEFAULT_ROTATION_MARGIN_MS,
    private val maxRetryBackoffMillis: Long = MAX_RETRY_BACKOFF_MS,
) {
    init {
        require(rotationMarginMillis >= 0)
        require(maxRetryBackoffMillis >= 0)
    }

    private val mutex = Mutex()
    private var initialized = false
    private var record: StoredCredential? = null
    private var accountEpoch = 0L
    private var inFlight: Deferred<AccessResult>? = null
    private var nextRetryMillis = 0L
    private var reauthenticationReason: ReauthenticationReason? = null
    private val mutableState = MutableStateFlow(AuthenticationState.SIGNED_OUT)
    val state: StateFlow<AuthenticationState> = mutableState.asStateFlow()

    /** Non-secret description of the active credential, for UI/diagnostics only. */
    suspend fun snapshot(): Credential? = mutex.withLock { snapshotLocked() }

    /** Called only after an explicit successful sign-in; never stores a password. */
    suspend fun establish(credential: Credential) = mutex.withLock {
        val replacement = StoredCredential(credential)
        store.write(replacement)
        accountEpoch++
        inFlight?.cancel()
        inFlight = null
        record = replacement
        initialized = true
        nextRetryMillis = 0
        reauthenticationReason = null
        mutableState.value = AuthenticationState.READY
    }

    /**
     * Clears local credentials before returning. The returned value is only for a
     * best-effort server revocation in the caller; never log or persist it after this.
     */
    suspend fun logout(): Credential? = mutex.withLock {
        // A logout can be the first thing this process does after a restart, so the
        // durable record must be read before it can be cleared and revoked.
        ensureInitializedLocked()
        val previous = record?.credential
        store.write(null)
        accountEpoch++
        inFlight?.cancel()
        inFlight = null
        record = null
        initialized = true
        nextRetryMillis = 0
        reauthenticationReason = null
        mutableState.value = AuthenticationState.SIGNED_OUT
        previous
    }

    /**
     * Resolve a credential usable right now.
     *
     * Pass the token that a request was rejected with so a late 401 for an older
     * token reuses the already-installed newer credential instead of provoking
     * another rotation.
     *
     * For [CredentialKind.DEVICE] a rejected current token is a confirmed expiry or
     * revocation: the credential is discarded and reauthentication is reported.
     */
    suspend fun accessToken(rejectedAccessToken: String? = null): AccessResult {
        val decision = mutex.withLock {
            if (!ensureInitializedLocked()) {
                return@withLock Decision.Return(AccessResult.StorageUnavailable)
            }
            val snapshot = record ?: return@withLock Decision.Return(noCredentialResultLocked())
            // Join an existing exchange before interpreting the persisted marker.
            inFlight?.let { return@withLock Decision.Await(it) }

            if (snapshot.rotationState != PersistedCredentialState.READY) {
                // A rotating credential whose outcome is unknown must not be reused:
                // the server revokes the family when a rotated value is presented.
                return@withLock Decision.Return(AccessResult.RotationOutcomeUnknown)
            }

            val credential = snapshot.credential
            val now = nowMillis()
            val rejectedCurrent = rejectedAccessToken == credential.accessToken

            when (credential.kind) {
                CredentialKind.DEVICE -> return@withLock Decision.Return(
                    deviceAccessLocked(snapshot, rejectedCurrent, now),
                )

                CredentialKind.SESSION -> Unit
            }

            val rotateAt = credential.rotateAtMillis ?: credential.expiresAtMillis
            val nearRotation = rotateAt - now <= rotationMarginMillis
            if (!rejectedCurrent && !nearRotation) {
                return@withLock Decision.Return(credential.available())
            }
            if (credential.isExpiredAt(now)) {
                return@withLock Decision.Return(expiredRotationLocked())
            }
            if (now < nextRetryMillis) {
                return@withLock Decision.Return(
                    if (!rejectedCurrent && !credential.isExpiredAt(now)) {
                        credential.available()
                    } else {
                        AccessResult.RetryLater(nextRetryMillis)
                    },
                )
            }

            // Crash-safe marker: an old rotating credential is never silently retried
            // after an ambiguous process death or lost response.
            try {
                val pending = snapshot.copy(rotationState = PersistedCredentialState.IN_FLIGHT)
                store.write(pending)
                record = pending
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withLock Decision.Return(AccessResult.StorageUnavailable)
            }

            val epoch = accountEpoch
            mutableState.value = AuthenticationState.ROTATING
            val operation = scope.async(start = CoroutineStart.LAZY) {
                rotate(snapshot, epoch, rejectedCurrent)
            }
            inFlight = operation
            operation.start()
            Decision.Await(operation)
        }
        return when (decision) {
            is Decision.Return -> decision.result
            is Decision.Await -> try {
                decision.operation.await()
            } catch (cancelled: CancellationException) {
                // Account changes cancel old rotation work; cancellation of this caller
                // still propagates normally and cannot cancel other waiting callers.
                currentCoroutineContext().ensureActive()
                AccessResult.SessionChanged
            }
        }
    }

    /** @return false when the durable record could not be read. */
    private suspend fun ensureInitializedLocked(): Boolean {
        if (initialized) return true
        return try {
            record = store.read()
            mutableState.value = when {
                record == null -> AuthenticationState.SIGNED_OUT
                record?.rotationState == PersistedCredentialState.READY -> AuthenticationState.READY
                else -> AuthenticationState.ROTATION_OUTCOME_UNKNOWN
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            initialized = true
        }
    }

    private suspend fun snapshotLocked(): Credential? {
        ensureInitializedLocked()
        return record?.credential
    }

    private fun noCredentialResultLocked(): AccessResult =
        if (mutableState.value == AuthenticationState.REAUTHENTICATION_REQUIRED) {
            AccessResult.Reauthenticate(reauthenticationReason)
        } else {
            AccessResult.SignedOut
        }

    /**
     * Device credentials have no renewal. The only correct outcomes are "use it"
     * and "it is finished".
     */
    private suspend fun deviceAccessLocked(
        snapshot: StoredCredential,
        rejectedCurrent: Boolean,
        now: Long,
    ): AccessResult {
        val credential = snapshot.credential
        if (credential.isExpiredAt(now) || rejectedCurrent) {
            return clearForReauthenticationLocked(
                if (credential.isExpiredAt(now)) {
                    ReauthenticationReason.CREDENTIAL_EXPIRED
                } else {
                    ReauthenticationReason.REVOKED
                },
            )
        }
        return credential.available()
    }

    private suspend fun expiredRotationLocked(): AccessResult =
        clearForReauthenticationLocked(ReauthenticationReason.ROTATION_EXPIRED)

    private suspend fun clearForReauthenticationLocked(reason: ReauthenticationReason): AccessResult {
        try {
            store.write(null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return AccessResult.StorageUnavailable
        }
        record = null
        reauthenticationReason = reason
        mutableState.value = AuthenticationState.REAUTHENTICATION_REQUIRED
        return AccessResult.Reauthenticate(reason)
    }

    private suspend fun rotate(
        snapshot: StoredCredential,
        epoch: Long,
        rejectedCurrent: Boolean,
    ): AccessResult {
        val result = try {
            rotator.rotate(snapshot.credential)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A generic I/O exception says nothing about whether rotation happened.
            RotationResult.OutcomeUnknown
        }
        return mutex.withLock {
            if (epoch != accountEpoch) return@withLock AccessResult.SessionChanged
            inFlight = null
            try {
                when (result) {
                    is RotationResult.Accepted -> {
                        val now = nowMillis()
                        if (result.accessToken.isBlank() ||
                            result.rotateAtMillis <= now ||
                            result.sessionExpiresAtMillis <= now
                        ) {
                            return@withLock uncertainLocked(snapshot)
                        }
                        val replacement = StoredCredential(
                            snapshot.credential.copy(
                                accessToken = result.accessToken,
                                expiresAtMillis = result.rotateAtMillis,
                                rotateAtMillis = result.rotateAtMillis,
                                sessionExpiresAtMillis = result.sessionExpiresAtMillis,
                                generation = snapshot.credential.generation + 1,
                            ),
                        )
                        store.write(replacement)
                        record = replacement
                        nextRetryMillis = 0
                        mutableState.value = AuthenticationState.READY
                        replacement.credential.available()
                    }

                    is RotationResult.Retryable -> {
                        val ready = snapshot.copy(rotationState = PersistedCredentialState.READY)
                        store.write(ready)
                        record = ready
                        val bounded = result.retryAfterMillis.coerceIn(1_000, maxRetryBackoffMillis)
                        nextRetryMillis = nowMillis() + bounded
                        mutableState.value = AuthenticationState.TEMPORARILY_UNAVAILABLE
                        if (!rejectedCurrent && !snapshot.credential.isExpiredAt(nowMillis())) {
                            snapshot.credential.available()
                        } else {
                            AccessResult.RetryLater(nextRetryMillis)
                        }
                    }

                    is RotationResult.Rejected -> {
                        clearForReauthenticationLocked(result.reason)
                    }

                    RotationResult.OutcomeUnknown -> uncertainLocked(snapshot)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The preflight IN_FLIGHT marker remains durable if final persistence
                // fails. Mark memory uncertain too, preventing reuse of the old value.
                record = snapshot.copy(rotationState = PersistedCredentialState.OUTCOME_UNKNOWN)
                mutableState.value = AuthenticationState.ROTATION_OUTCOME_UNKNOWN
                AccessResult.StorageUnavailable
            }
        }
    }

    private suspend fun uncertainLocked(snapshot: StoredCredential): AccessResult {
        val unknown = snapshot.copy(rotationState = PersistedCredentialState.OUTCOME_UNKNOWN)
        store.write(unknown)
        record = unknown
        mutableState.value = AuthenticationState.ROTATION_OUTCOME_UNKNOWN
        return AccessResult.RotationOutcomeUnknown
    }

    private fun Credential.available() = AccessResult.Available(accessToken, expiresAtMillis, generation)

    private sealed interface Decision {
        data class Return(val result: AccessResult) : Decision
        data class Await(val operation: Deferred<AccessResult>) : Decision
    }

    private companion object {
        /**
         * A session rotates every 15 minutes server-side. Two minutes of headroom
         * absorbs ordinary clock skew without renewing on every request.
         */
        const val DEFAULT_ROTATION_MARGIN_MS = 2 * 60 * 1_000L
        const val MAX_RETRY_BACKOFF_MS = 5 * 60 * 1_000L
    }
}
