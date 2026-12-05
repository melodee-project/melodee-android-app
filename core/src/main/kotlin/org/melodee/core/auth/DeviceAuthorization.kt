package org.melodee.core.auth

/**
 * One poll outcome from `POST /api/v1/auth/device/token`.
 *
 * The server answers with OAuth-style machine codes inside a JSON error envelope
 * (`{"error":{"code":"authorization_pending"}}`) using HTTP 400 for pending,
 * slow-down, denial and expiry. Transport adapters translate that wire shape to
 * this enum; the polling policy stays platform free.
 */
sealed interface DevicePollOutcome {
    data class Approved(
        val accessToken: String,
        val expiresInSeconds: Long,
        val scopes: List<String>,
    ) : DevicePollOutcome {
        override fun toString() = "DevicePollOutcome.Approved(credentials=<redacted>, scopes=$scopes)"
    }

    data object Pending : DevicePollOutcome
    data object SlowDown : DevicePollOutcome
    data object Denied : DevicePollOutcome
    data object Expired : DevicePollOutcome

    /** Rate limited, unavailable, or an unrecognised code. Retryable only when bounded. */
    data class Failed(val code: String, val message: String) : DevicePollOutcome
}

/** Starts and polls one device-authorization grant. */
interface DeviceAuthorizationTransport {
    suspend fun poll(deviceCode: String): DevicePollOutcome
}

data class DeviceAuthorizationRequest(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Long,
    val intervalSeconds: Int,
)

sealed interface DeviceAuthorizationResult {
    data class Approved(
        val accessToken: String,
        val expiresAtMillis: Long,
        val scopes: List<String>,
    ) : DeviceAuthorizationResult {
        override fun toString() =
            "DeviceAuthorizationResult.Approved(credentials=<redacted>, scopes=$scopes, expiresAtMillis=$expiresAtMillis)"
    }

    data object Denied : DeviceAuthorizationResult
    data object Expired : DeviceAuthorizationResult
    data object Cancelled : DeviceAuthorizationResult
    data class Failed(val code: String, val message: String) : DeviceAuthorizationResult
}

/**
 * Platform-independent device-authorization polling policy.
 *
 * Guarantees:
 * - never polls faster than the server's `interval` (default 5 s, floor 2 s);
 * - `slow_down` increases the interval by 5 s and continues;
 * - the grant expires at the server-provided deadline, using a monotonic clock so
 *   a wall-clock change cannot extend or end the flow early;
 * - cancellation stops further requests;
 * - transient faults (429, 5xx, offline) back off exponentially and give up after
 *   [maxConsecutiveFailures] so a dead network cannot spin forever.
 */
class DeviceAuthorizationPoller(
    private val transport: DeviceAuthorizationTransport,
    private val monoNowMillis: () -> Long,
    private val sleep: suspend (Long) -> Unit,
    private val wallClockMillis: () -> Long,
    private val maxConsecutiveFailures: Int = DEFAULT_MAX_FAILURES,
) {
    init {
        require(maxConsecutiveFailures > 0)
    }

    suspend fun await(
        request: DeviceAuthorizationRequest,
        isCancelled: () -> Boolean = { false },
    ): DeviceAuthorizationResult {
        val deadline = monoNowMillis() + request.expiresInSeconds * 1_000L
        var intervalMillis = (request.intervalSeconds.coerceAtLeast(MIN_INTERVAL_SECONDS) * 1_000L)
        var consecutiveFailures = 0
        while (true) {
            if (isCancelled()) return DeviceAuthorizationResult.Cancelled
            val remaining = deadline - monoNowMillis()
            if (remaining <= 0) return DeviceAuthorizationResult.Expired
            sleep(minOf(intervalMillis, remaining))
            if (isCancelled()) return DeviceAuthorizationResult.Cancelled
            if (monoNowMillis() >= deadline) return DeviceAuthorizationResult.Expired

            when (val outcome = transport.poll(request.deviceCode)) {
                is DevicePollOutcome.Approved -> {
                    if (outcome.accessToken.isBlank() || outcome.expiresInSeconds <= 0) {
                        return DeviceAuthorizationResult.Failed(
                            "invalid_response",
                            "The server did not return a usable credential",
                        )
                    }
                    return DeviceAuthorizationResult.Approved(
                        accessToken = outcome.accessToken,
                        expiresAtMillis = wallClockMillis() + outcome.expiresInSeconds * 1_000L,
                        scopes = outcome.scopes,
                    )
                }

                DevicePollOutcome.Pending -> {
                    consecutiveFailures = 0
                }

                DevicePollOutcome.SlowDown -> {
                    consecutiveFailures = 0
                    intervalMillis += SLOW_DOWN_INCREMENT_MILLIS
                }

                DevicePollOutcome.Denied -> return DeviceAuthorizationResult.Denied
                DevicePollOutcome.Expired -> return DeviceAuthorizationResult.Expired

                is DevicePollOutcome.Failed -> {
                    consecutiveFailures++
                    if (consecutiveFailures >= maxConsecutiveFailures) {
                        return DeviceAuthorizationResult.Failed(outcome.code, outcome.message)
                    }
                    intervalMillis = (intervalMillis * 2).coerceAtMost(MAX_BACKOFF_MILLIS)
                }
            }
        }
    }

    companion object {
        const val MIN_INTERVAL_SECONDS = 2
        const val SLOW_DOWN_INCREMENT_MILLIS = 5_000L
        const val MAX_BACKOFF_MILLIS = 30_000L
        const val DEFAULT_MAX_FAILURES = 5
    }
}
