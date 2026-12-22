package org.melodee.core.playback

/**
 * Facts extracted from a player error. Deliberately contains no Media3/OkHttp types so
 * classification and recovery timing stay Android-independent.
 */
data class PlaybackFailureFacts(
    val httpStatus: Int? = null,
    val authenticationFailure: Boolean = false,
    val assetChanged: Boolean = false,
    val networkOrIoFailure: Boolean = false,
    val formatOrDecoderFailure: Boolean = false,
)

enum class PlaybackFailureKind {
    AUTHENTICATION,
    ASSET_CHANGED,
    TRANSIENT,
    TRACK_UNRECOVERABLE,
    UNKNOWN,
}

enum class RecoveryActionKind { STOP, RETRY, WAIT_FOR_NETWORK, SKIP_NEXT }

data class RecoveryAction(
    val kind: RecoveryActionKind,
    val delayMillis: Long = 0,
    /** Re-open the current representation from byte zero after cache invalidation. */
    val reloadFromStart: Boolean = false,
) {
    companion object {
        val stop = RecoveryAction(RecoveryActionKind.STOP)
        val waitForNetwork = RecoveryAction(RecoveryActionKind.WAIT_FOR_NETWORK)
        val skipNext = RecoveryAction(RecoveryActionKind.SKIP_NEXT)
    }
}

/**
 * Per playback occurrence retry state. [consecutiveSkippedFailures] spans occurrences
 * and is reset only when a track actually reaches READY and plays.
 */
data class PlaybackRecoveryState(
    val occurrenceId: String? = null,
    val transientAttempts: Int = 0,
    val assetReloadUsed: Boolean = false,
    val waitingForNetwork: Boolean = false,
    val consecutiveSkippedFailures: Int = 0,
)

data class RecoveryDecision(
    val state: PlaybackRecoveryState,
    val action: RecoveryAction,
)

/**
 * Bounded, user-priority playback recovery.
 *
 * The policy never decides that an authentication problem is a bad track, never
 * retries without limit, and never advances the queue while the listener has paused.
 * The service owns timers and player commands; it calls back with user actions (which
 * cancel a pending decision) and with READY/playing observations (which reset limits).
 */
class PlaybackRecoveryPolicy(
    private val transientDelaysMillis: List<Long> = listOf(2_000L, 5_000L, 10_000L, 20_000L, 30_000L),
    private val maxConsecutiveAutoSkips: Int = 5,
) {
    init {
        require(transientDelaysMillis.isNotEmpty())
        require(transientDelaysMillis.all { it >= 0 })
        require(maxConsecutiveAutoSkips > 0)
    }

    fun classify(facts: PlaybackFailureFacts): PlaybackFailureKind = when {
        facts.authenticationFailure || facts.httpStatus == 401 || facts.httpStatus == 403 ->
            PlaybackFailureKind.AUTHENTICATION
        facts.assetChanged || facts.httpStatus == 416 -> PlaybackFailureKind.ASSET_CHANGED
        facts.formatOrDecoderFailure || facts.httpStatus == 404 || facts.httpStatus == 410 ->
            PlaybackFailureKind.TRACK_UNRECOVERABLE
        facts.networkOrIoFailure || facts.httpStatus == 408 || facts.httpStatus == 425 ||
            facts.httpStatus == 429 || (facts.httpStatus ?: 0) in 500..599 ->
            PlaybackFailureKind.TRANSIENT
        (facts.httpStatus ?: 0) in 400..499 -> PlaybackFailureKind.TRACK_UNRECOVERABLE
        else -> PlaybackFailureKind.UNKNOWN
    }

    fun onFailure(
        state: PlaybackRecoveryState,
        facts: PlaybackFailureFacts,
        occurrenceId: String,
        playWhenReady: Boolean,
        networkAvailable: Boolean,
        hasNext: Boolean,
    ): RecoveryDecision {
        val current = state.forOccurrence(occurrenceId)
        if (!playWhenReady) return RecoveryDecision(current, RecoveryAction.stop)

        return when (classify(facts)) {
            PlaybackFailureKind.AUTHENTICATION ->
                RecoveryDecision(current.copy(waitingForNetwork = false), RecoveryAction.stop)

            PlaybackFailureKind.ASSET_CHANGED -> {
                if (!current.assetReloadUsed) {
                    RecoveryDecision(
                        current.copy(
                            assetReloadUsed = true,
                            waitingForNetwork = false,
                        ),
                        RecoveryAction(RecoveryActionKind.RETRY, reloadFromStart = true),
                    )
                } else {
                    unrecoverable(current, hasNext)
                }
            }

            PlaybackFailureKind.TRANSIENT -> when {
                !networkAvailable -> RecoveryDecision(
                    current.copy(waitingForNetwork = true),
                    RecoveryAction.waitForNetwork,
                )

                current.transientAttempts < transientDelaysMillis.size -> RecoveryDecision(
                    current.copy(
                        transientAttempts = current.transientAttempts + 1,
                        waitingForNetwork = false,
                    ),
                    RecoveryAction(
                        RecoveryActionKind.RETRY,
                        delayMillis = transientDelaysMillis[current.transientAttempts],
                    ),
                )

                else -> unrecoverable(current, hasNext)
            }

            PlaybackFailureKind.TRACK_UNRECOVERABLE -> unrecoverable(current, hasNext)

            PlaybackFailureKind.UNKNOWN ->
                RecoveryDecision(current.copy(waitingForNetwork = false), RecoveryAction.stop)
        }
    }

    /** Network loss before a scheduled retry makes the service wait instead of firing it. */
    fun onNetworkLost(
        state: PlaybackRecoveryState,
        occurrenceId: String,
    ): PlaybackRecoveryState? {
        if (state.occurrenceId != occurrenceId) return null
        if (state.transientAttempts == 0 && !state.waitingForNetwork) return null
        return state.copy(waitingForNetwork = true)
    }

    /** A validated network returning permits one immediate attempt, outside the backoff count. */
    fun onNetworkRegained(
        state: PlaybackRecoveryState,
        occurrenceId: String,
        playWhenReady: Boolean,
    ): RecoveryDecision? {
        if (state.occurrenceId != occurrenceId || !state.waitingForNetwork) return null
        if (!playWhenReady) return RecoveryDecision(state.copy(waitingForNetwork = false), RecoveryAction.stop)
        return RecoveryDecision(
            state.copy(waitingForNetwork = false),
            RecoveryAction(RecoveryActionKind.RETRY),
        )
    }

    /** A manual or automatic track occurrence change keeps only the shared skip streak. */
    fun onTrackChanged(
        state: PlaybackRecoveryState,
        occurrenceId: String,
    ): PlaybackRecoveryState = state.copy(
        occurrenceId = occurrenceId,
        transientAttempts = 0,
        assetReloadUsed = false,
        waitingForNetwork = false,
    )

    /** Reaching READY while actually playing clears every failure limit. */
    fun onReadyAndPlaying(state: PlaybackRecoveryState): PlaybackRecoveryState = state.copy(
        transientAttempts = 0,
        assetReloadUsed = false,
        waitingForNetwork = false,
        consecutiveSkippedFailures = 0,
    )

    private fun unrecoverable(
        state: PlaybackRecoveryState,
        hasNext: Boolean,
    ): RecoveryDecision = when {
        !hasNext || state.consecutiveSkippedFailures >= maxConsecutiveAutoSkips ->
            RecoveryDecision(state.copy(waitingForNetwork = false), RecoveryAction.stop)

        else -> RecoveryDecision(
            state.copy(
                waitingForNetwork = false,
                consecutiveSkippedFailures = state.consecutiveSkippedFailures + 1,
            ),
            RecoveryAction.skipNext,
        )
    }

    private fun PlaybackRecoveryState.forOccurrence(id: String): PlaybackRecoveryState =
        if (occurrenceId == id) this else PlaybackRecoveryState(occurrenceId = id, consecutiveSkippedFailures = consecutiveSkippedFailures)
}
