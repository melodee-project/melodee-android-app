package org.melodee.android.live.auth

import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.melodee.android.live.api.ApiException
import org.melodee.android.live.api.ApiProtocolException
import org.melodee.android.live.api.ForbiddenApiException
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.api.ServerOrigin
import org.melodee.android.live.api.UnauthorizedApiException
import org.melodee.core.auth.AccessResult
import org.melodee.core.auth.AccountScope
import org.melodee.core.auth.AuthenticationState
import org.melodee.core.auth.Credential
import org.melodee.core.auth.CredentialKind
import org.melodee.core.auth.CredentialRotator
import org.melodee.core.auth.DeviceAuthorizationPoller
import org.melodee.core.auth.DeviceAuthorizationRequest
import org.melodee.core.auth.DeviceAuthorizationResult
import org.melodee.core.auth.DeviceAuthorizationTransport
import org.melodee.core.auth.ReauthenticationReason
import org.melodee.core.auth.SessionCoordinator
import org.melodee.core.auth.SessionStore
import org.melodee.core.paging.ServerPageLimits

/**
 * What the user must do in a browser to approve this install.
 *
 * [verificationUri] is validated to remain on the configured Melodee origin; it is
 * the server's Auth UI approval page, not an API route.
 */
data class DeviceLoginPrompt(
    val origin: ServerOrigin,
    val userCode: String,
    val verificationUri: String,
    val expiresAtMillis: Long,
    val intervalSeconds: Int,
)

sealed interface LiveLoginResult {
    data class Success(val account: LiveAccount) : LiveLoginResult
    data class Failure(val message: String, val reauthenticationRequired: Boolean = false) : LiveLoginResult
    data object Cancelled : LiveLoginResult
}

/**
 * Server-published policy the client needs before it makes decisions of its own:
 * the play-qualification thresholds and the maximum page size.
 *
 * These are read from the authenticated `GET /api/v1/capabilities`. The server
 * re-qualifies every reported play, so this is a local pre-check, never authority.
 */
data class ServerPolicySnapshot(
    val playPolicy: org.melodee.core.report.PlayReportingPolicy,
    val defaultPageSize: Int,
    val maxPageSize: Int,
    val apiVersion: String,
    val serverVersion: String,
    val trackContext: Boolean = false,
    val mixFilters: Boolean = false,
    val communityRatings: Boolean = false,
    val favoritesReleases: Boolean = false,
    val accountAvatar: Boolean = false,
    val dynamicPlaylists: Boolean = false,
    val playlistListCounts: Boolean = false,
    val seededRandomPaging: Boolean = false,
    val nativePlaybackPresence: Boolean = false,
)

/**
 * Version labels and additive capabilities the UI may honestly offer.
 *
 * A missing feature flag is a "not supported by this server" decision, never an
 * invitation to send a filter the server would silently ignore.
 */
data class ServerInfo(
    val apiVersion: String = "",
    val serverVersion: String = "",
    val fetchedAtMillis: Long = 0,
    val trackContext: Boolean = false,
    val mixFilters: Boolean = false,
    val communityRatings: Boolean = false,
    val favoritesReleases: Boolean = false,
    val accountAvatar: Boolean = false,
    val dynamicPlaylists: Boolean = false,
    val playlistListCounts: Boolean = false,
    val seededRandomPaging: Boolean = false,
    val nativePlaybackPresence: Boolean = false,
    val defaultPageSize: Int = ServerPageLimits.LEGACY_DEFAULT_PAGE_SIZE,
    val maxPageSize: Int = ServerPageLimits.LEGACY_MAX_PAGE_SIZE,
)

class NotSignedInException : Exception("Sign in to a Melodee server")
class ReauthenticationRequiredException(val reason: ReauthenticationReason?) :
    Exception("Sign in again to continue")
class SessionTemporarilyUnavailableException : Exception("The server is temporarily unavailable")
class SessionOutcomeUnknownException : Exception("Your sign-in could not be confirmed; sign in again")
class SessionStorageUnavailableException : Exception("Secure session storage is unavailable")

/**
 * App-scoped owner of the one authentication coordinator.
 *
 * The Android application uses the server's device-authorization grant: a public
 * client id, no embedded secret, browser approval inside the server's own Auth UI,
 * and a scoped automation credential with a server-reported absolute expiry. This
 * credential is deliberately *not* renewable, so this class never schedules a
 * refresh for it. The same coordinator still handles a rotating interactive
 * session credential if one is ever provisioned, using the real
 * `/api/v1/auth/refresh` contract.
 */
class LiveSessionManager(
    private val api: MelodeeApi,
    private val store: SessionStore,
    private val accountStore: AccountMetadataStore,
    private val scope: CoroutineScope,
    private val allowInsecureLoopback: Boolean,
    private val onSessionCleared: suspend () -> Unit = {},
    rotator: CredentialRotator? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val coordinator = SessionCoordinator(
        store = store,
        rotator = rotator ?: HttpTokenRefresher(api, allowInsecureLoopback),
        scope = scope,
        nowMillis = nowMillis,
    )

    val authState: StateFlow<AuthenticationState> = coordinator.state
    val account: Flow<LiveAccount?> = accountStore.accountFlow
    private var renewalJob: Job? = null

    private data class ScopedPageLimits(
        val serverId: String,
        val accountId: String,
        val limits: ServerPageLimits,
    )

    @Volatile
    private var pageLimits: ScopedPageLimits? = null

    /**
     * The page bounds learned from this account's capabilities.
     *
     * A missing cache (before sign-in discovery completes or after account change)
     * uses the historical API bounds. A server that lowered its maximum is repaired
     * by the invalid-limit retry in the catalog rather than by guessing a new limit.
     */
    fun pageLimits(account: AccountScope): ServerPageLimits {
        val cached = pageLimits
        return cached?.takeIf {
            it.serverId == account.serverId && it.accountId == account.accountId
        }?.limits ?: ServerPageLimits.LEGACY
    }

    suspend fun currentAccount(): LiveAccount? = accountStore.current()

    suspend fun lastServer(): String? = accountStore.lastServer()

    /** Server-reported credential facts for the settings UI. Never a token. */
    suspend fun credentialMetadata(): CredentialMetadata = accountStore.credentialMetadata()

    suspend fun credential(): Credential? = coordinator.snapshot()

    /**
     * Start a device-authorization sign-in.
     *
     * [onPrompt] is invoked exactly once with the code and verification URL so the
     * caller can open a Custom Tab. The returned result is the final grant outcome;
     * it never reports success before the server issued a credential.
     */
    suspend fun signIn(
        rawOrigin: String,
        isCancelled: () -> Boolean = { false },
        onPrompt: (DeviceLoginPrompt) -> Unit,
    ): LiveLoginResult {
        val origin = OriginPolicy.normalize(rawOrigin, allowInsecureLoopback).getOrElse {
            return LiveLoginResult.Failure(it.message ?: "Enter a valid HTTPS server address")
        }
        // Public pre-login discovery. Confirms the endpoint shape before any code.
        val discovery = try {
            api.authCapabilities(origin)
        } catch (error: ApiException) {
            return LiveLoginResult.Failure(
                if (error.statusCode >= 500) "The Melodee server is unavailable right now"
                else "The server rejected the connection (${error.code})",
            )
        } catch (error: ApiProtocolException) {
            return LiveLoginResult.Failure("This server does not publish the Melodee native API")
        } catch (error: IOException) {
            return LiveLoginResult.Failure("Could not reach the Melodee server")
        }
        if (!discovery.browserSessions) {
            return LiveLoginResult.Failure(
                "This server cannot complete a browser sign-in, so a device code cannot be approved",
            )
        }
        val code = try {
            api.requestDeviceCode(origin, ANDROID_CLIENT_ID, REQUESTED_SCOPES)
        } catch (error: ApiException) {
            return LiveLoginResult.Failure(clientRejectionMessage(error))
        } catch (error: IOException) {
            return LiveLoginResult.Failure("Could not reach the Melodee server")
        } catch (error: ApiProtocolException) {
            return LiveLoginResult.Failure("The server returned an incompatible sign-in response")
        }
        if (code.deviceCode.isBlank() || code.userCode.isBlank() || code.expiresIn <= 0) {
            return LiveLoginResult.Failure("The server returned an incomplete sign-in code")
        }
        val verification = OriginPolicy.resolveSameOrigin(origin, code.verificationUri)
            ?: return LiveLoginResult.Failure(
                "The server's approval page is not on the same origin as this server",
            )
        val prompt = DeviceLoginPrompt(
            origin = origin,
            userCode = code.userCode,
            verificationUri = verification.toString(),
            expiresAtMillis = nowMillis() + code.expiresIn * 1_000,
            intervalSeconds = code.interval,
        )
        onPrompt(prompt)

        val poller = DeviceAuthorizationPoller(
            transport = object : DeviceAuthorizationTransport {
                override suspend fun poll(deviceCode: String) =
                    api.pollDeviceToken(origin, ANDROID_CLIENT_ID, deviceCode)
            },
            monoNowMillis = nowMillis,
            sleep = sleep,
            wallClockMillis = nowMillis,
        )
        val outcome = poller.await(
            DeviceAuthorizationRequest(
                deviceCode = code.deviceCode,
                userCode = code.userCode,
                verificationUri = prompt.verificationUri,
                expiresInSeconds = code.expiresIn,
                intervalSeconds = code.interval,
            ),
            isCancelled = isCancelled,
        )
        return when (outcome) {
            is DeviceAuthorizationResult.Approved -> completeDeviceLogin(origin, outcome)
            DeviceAuthorizationResult.Denied -> LiveLoginResult.Failure(
                "Sign-in was denied. Nothing was authorised.",
                reauthenticationRequired = true,
            )
            DeviceAuthorizationResult.Expired -> LiveLoginResult.Failure(
                "The sign-in code expired. Start over to get a new code.",
                reauthenticationRequired = true,
            )
            DeviceAuthorizationResult.Cancelled -> LiveLoginResult.Cancelled
            is DeviceAuthorizationResult.Failed -> LiveLoginResult.Failure(outcome.message)
        }
    }

    private suspend fun completeDeviceLogin(
        origin: ServerOrigin,
        approved: DeviceAuthorizationResult.Approved,
    ): LiveLoginResult {
        val principal = try {
            api.principal(origin, approved.accessToken)
        } catch (error: UnauthorizedApiException) {
            return LiveLoginResult.Failure("The server rejected the issued credential")
        } catch (error: ForbiddenApiException) {
            return LiveLoginResult.Failure("The server issued a credential this server refuses to use")
        } catch (error: ApiException) {
            return LiveLoginResult.Failure("The Melodee server is unavailable right now")
        } catch (error: IOException) {
            // The credential exists, but the account cannot be confirmed. Do not
            // pretend a session exists: ask the user to retry.
            return LiveLoginResult.Failure("Could not confirm the new sign-in; try again")
        }
        if (principal.accountId.isBlank()) {
            return LiveLoginResult.Failure("The server returned an incomplete account")
        }
        val next = LiveAccount(
            serverId = origin.id,
            accountId = principal.accountId,
            username = principal.displayName.ifBlank { "Melodee listener" },
        )
        val previous = accountStore.current()
        val accountChanged = previous != null &&
            (previous.serverId != next.serverId || previous.accountId != next.accountId)
        if (accountChanged) {
            pageLimits = null
            withContext(NonCancellable) { runCatching { onSessionCleared() } }
        }

        coordinator.establish(
            Credential(
                account = AccountScope(next.serverId, next.accountId),
                kind = CredentialKind.DEVICE,
                accessToken = approved.accessToken,
                expiresAtMillis = approved.expiresAtMillis,
                scopes = approved.scopes,
            ),
        )
        accountStore.save(next)
        accountStore.saveLastServer(next.serverId)
        accountStore.saveCredentialMetadata(
            CredentialMetadata(
                kind = CredentialKind.DEVICE.name,
                scopes = approved.scopes.toSet(),
                expiresAtMillis = approved.expiresAtMillis,
            ),
        )
        renewIfNeeded()
        return LiveLoginResult.Success(next)
    }

    suspend fun logout() {
        val previousAccount = accountStore.current()
        val origin = previousAccount?.let {
            OriginPolicy.normalize(it.serverId, allowInsecureLoopback).getOrNull()
        }
        val credential = coordinator.logout()
        pageLimits = null
        previousAccount?.let { accountStore.saveLastServer(it.serverId) }
        accountStore.clear()
        renewalJob?.cancel()
        withContext(NonCancellable) { runCatching { onSessionCleared() } }
        if (origin != null && credential != null) {
            withContext(Dispatchers.IO + NonCancellable) {
                runCatching {
                    when (credential.kind) {
                        CredentialKind.DEVICE ->
                            api.revokeAutomationCredential(origin, credential.accessToken)
                        CredentialKind.SESSION ->
                            api.logoutSession(origin, credential.accessToken)
                    }
                }
            }
        }
    }

    /**
     * Resolve a credential for a request. Pass the bearer a stream request was
     * rejected with so a late 401 reuses an already-rotated token instead of
     * rotating again.
     */
    suspend fun accessToken(rejectedAccessToken: String? = null): AccessResult =
        coordinator.accessToken(rejectedAccessToken)

    /**
     * Reads the published play policy and page-size bound with the active credential.
     * Failure is non-fatal: the client keeps a conservative default and the server
     * still re-qualifies every event.
     */
    suspend fun refreshServerPolicy(): Result<ServerPolicySnapshot> = runCatching {
        val accountBefore = accountStore.current()
        val capabilities = authorized { origin, token -> api.capabilities(origin, token) }
        val accountAfter = accountStore.current()
        val limits = ServerPageLimits.fromCapabilities(
            defaultPageSize = capabilities.defaultPageSize,
            maxPageSize = capabilities.maxPageSize,
        )
        if (accountBefore?.serverId == accountAfter?.serverId &&
            accountBefore?.accountId == accountAfter?.accountId &&
            accountAfter != null
        ) {
            pageLimits = ScopedPageLimits(accountAfter.serverId, accountAfter.accountId, limits)
        }
        ServerPolicySnapshot(
            playPolicy = org.melodee.core.report.PlayReportingPolicy(
                revision = capabilities.playPolicyRevision,
                minimumPlayedMs = capabilities.playMinimumPlayedMs,
                minimumFractionBasisPoints = capabilities.playMinimumFractionBasisPoints,
            ),
            defaultPageSize = limits.defaultPageSize,
            maxPageSize = limits.maxPageSize,
            apiVersion = capabilities.apiVersion,
            serverVersion = capabilities.serverVersion,
            trackContext = capabilities.trackContext,
            mixFilters = capabilities.mixFilters,
            communityRatings = capabilities.communityRatings,
            favoritesReleases = capabilities.favoritesReleases,
            accountAvatar = capabilities.accountAvatar,
            dynamicPlaylists = capabilities.dynamicPlaylists != null,
            playlistListCounts = capabilities.playlistListCounts,
            seededRandomPaging = capabilities.seededRandomPaging,
            nativePlaybackPresence = capabilities.nativePlaybackPresence,
        )
    }

    /**
     * Runs authenticated work with at most one recovery attempt.
     *
     * A `401` asks the coordinator for a credential, passing the rejected value so a
     * late failure reuses any already-installed newer credential instead of rotating
     * again. The original request is replayed once. A `403` is returned to the caller
     * unchanged: it is a permission decision, not a stale credential.
     */
    suspend fun <T> authorized(block: suspend (ServerOrigin, String) -> T): T {
        val account = accountStore.current() ?: throw NotSignedInException()
        val origin = OriginPolicy.normalize(account.serverId, allowInsecureLoopback).getOrElse {
            throw NotSignedInException()
        }
        val first = coordinator.accessToken()
        val available = first as? AccessResult.Available ?: throw first.asException()
        return try {
            block(origin, available.accessToken)
        } catch (error: UnauthorizedApiException) {
            val recovered = coordinator.accessToken(available.accessToken)
            val retry = recovered as? AccessResult.Available ?: throw recovered.asException()
            try {
                block(origin, retry.accessToken)
            } catch (second: UnauthorizedApiException) {
                throw ReauthenticationRequiredException(null)
            }
        }
    }

    /**
     * Keeps a rotating interactive credential fresh while the app has useful work.
     *
     * A device credential has no renewal contract, so this returns immediately and
     * schedules nothing: there is no polling, no timer and no invented refresh.
     */
    fun renewIfNeeded() {
        renewalJob?.cancel()
        renewalJob = scope.launch { renewalLoop() }
    }

    private suspend fun renewalLoop() {
        while (scope.isActive) {
            val snapshot = coordinator.snapshot() ?: return
            if (snapshot.kind != CredentialKind.SESSION) return
            val rotateAt = snapshot.rotateAtMillis ?: return
            val wait = rotateAt - nowMillis() - ROTATION_MARGIN_MS
            if (wait > 0) sleep(wait)
            coordinator.accessToken()
            val after = coordinator.snapshot()
            if (after == null || after.kind != CredentialKind.SESSION) return
            if (after.generation == snapshot.generation) {
                // Rotation did not complete; back off instead of spinning.
                sleep(FAILED_ROTATION_BACKOFF_MS)
            }
        }
    }

    private fun clientRejectionMessage(error: ApiException): String = when {
        error.code == "invalid_client" ->
            "This Melodee server has not registered the Android client for device sign-in. " +
                "Ask the administrator to add `$ANDROID_CLIENT_ID` to MELODEE_DEVICE_CLIENT_IDS."
        error.statusCode == 429 ->
            "Too many sign-in attempts. Wait a few minutes and try again."
        error.statusCode >= 500 -> "The Melodee server is unavailable right now"
        else -> "The server rejected the sign-in request (${error.code})"
    }

    private fun AccessResult.asException(): Exception = when (this) {
        is AccessResult.Available -> error("Available is not an error")
        AccessResult.SignedOut -> NotSignedInException()
        is AccessResult.Reauthenticate -> ReauthenticationRequiredException(reason)
        AccessResult.RotationOutcomeUnknown -> SessionOutcomeUnknownException()
        AccessResult.StorageUnavailable -> SessionStorageUnavailableException()
        is AccessResult.RetryLater -> SessionTemporarilyUnavailableException()
        AccessResult.SessionChanged -> NotSignedInException()
    }

    companion object {
        /**
         * Explicitly registered public client id. It embeds no secret and must not
         * impersonate another first-party client (`melodee-cli`, `meloamp`).
         */
        const val ANDROID_CLIENT_ID = "melodee-android"

        /**
         * Least privilege derived from the routes this app actually calls:
         * - `catalog.read`: browse, search, detail, favorites list, artwork, stream
         * - `catalog.favorite.write`: favorite/unfavorite a Track
         * - `listener.read`: listener state, history, recent, autoplay
         * - `listener.write`: Track rating and dislike
         * - `playback.report`: POST /api/v1/plays
         */
        val REQUESTED_SCOPES: List<String> = listOf(
            "catalog.read",
            "catalog.favorite.write",
            "listener.read",
            "listener.write",
            "playback.report",
        )

        private const val ROTATION_MARGIN_MS = 2 * 60 * 1_000L
        private const val FAILED_ROTATION_BACKOFF_MS = 60 * 1_000L
    }
}
