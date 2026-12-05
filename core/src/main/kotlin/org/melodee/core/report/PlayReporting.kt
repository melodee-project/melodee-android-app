package org.melodee.core.report

import java.util.UUID

/**
 * Play qualification policy as published by `GET /api/v1/capabilities`.
 *
 * The server qualifies every reported event with the same policy and returns the
 * decision, but a client must decide locally whether an event is worth reporting
 * at all (`scrobbleEnabled`) so a skip does not become a stream of useless
 * requests. The client never invents a play: streaming bytes alone records one
 * only after the listening thresholds are met and `POST /api/v1/plays` accepts it.
 */
data class PlayReportingPolicy(
    val revision: Int = 1,
    val minimumPlayedMs: Long = 30_000L,
    val minimumFractionBasisPoints: Int = 5_000,
) {
    init {
        require(minimumPlayedMs >= 0)
        require(minimumFractionBasisPoints in 0..10_000)
    }

    /** Local pre-check only; the server remains authoritative. */
    fun qualifies(playedMs: Long, durationMs: Long?): Boolean {
        if (playedMs <= 0) return false
        if (playedMs < minimumPlayedMs) return false
        if (durationMs == null || durationMs <= 0) return true
        if (minimumFractionBasisPoints <= 0) return true
        return playedMs * 10_000 >= durationMs * minimumFractionBasisPoints
    }
}

enum class PlayCompletion(val wireValue: String) {
    COMPLETED("completed"),
    SKIPPED("skipped"),
    INTERRUPTED("interrupted"),
    UNKNOWN("unknown"),
}

/** One reportable listening fact. [eventId] is stable across retries. */
data class PendingPlay(
    val eventId: String,
    val trackId: String,
    val playedMs: Long,
    val completion: PlayCompletion,
    val occurredAtMillis: Long,
) {
    init {
        require(eventId.isNotBlank() && trackId.isNotBlank())
        require(playedMs >= 0)
    }
}

/**
 * Builds play events with a collision-resistant identity.
 *
 * The identity is generated **before** dispatch and persisted with the event, so
 * a retry after an ambiguous network outcome is an idempotent replay rather than
 * a second play. It contains no credentials, user data or track titles beyond the
 * public Track id.
 */
class PlayEventFactory(
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    fun create(
        trackId: String,
        playedMs: Long,
        completion: PlayCompletion,
    ): PendingPlay = PendingPlay(
        eventId = idGenerator(),
        trackId = trackId,
        playedMs = playedMs.coerceAtLeast(0),
        completion = completion,
        occurredAtMillis = nowMillis(),
    )
}

/**
 * Classify how playback of one track ended.
 *
 * [endedNaturally] is true only when the player reached the end of the media item
 * itself, not when the user pressed skip, stopped, or the service was destroyed.
 * The server still makes the final qualification decision.
 */
fun completionFor(
    endedNaturally: Boolean,
    playedMs: Long,
    durationMs: Long?,
): PlayCompletion = when {
    endedNaturally && durationMs != null && durationMs > 0 && playedMs >= durationMs * 95 / 100 ->
        PlayCompletion.COMPLETED
    endedNaturally -> PlayCompletion.COMPLETED
    playedMs <= 0 -> PlayCompletion.UNKNOWN
    durationMs != null && durationMs > 0 && playedMs >= durationMs * 90 / 100 ->
        PlayCompletion.COMPLETED
    playedMs >= 30_000 -> PlayCompletion.INTERRUPTED
    else -> PlayCompletion.SKIPPED
}
