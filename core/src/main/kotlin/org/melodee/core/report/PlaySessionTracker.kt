package org.melodee.core.report

/**
 * Accumulates how long a listener actually spent playing one Track.
 *
 * Fed only by player observations, never by wall-clock since the track started:
 * pauses, buffering stalls, seeks and service restarts must not inflate the number
 * the server uses to decide whether a play qualified.
 *
 * A seek forwards or backwards is detected by comparing the reported position with
 * the expected position and is not counted as listening.
 */
class PlaySessionTracker(
    private val policy: PlayReportingPolicy = PlayReportingPolicy(),
    private val maxSeekGapMs: Long = 5_000,
) {
    private var trackId: String? = null
    private var durationMs: Long? = null
    private var playedMs: Long = 0
    private var lastPositionMs: Long = 0
    private var lastTickMillis: Long = 0
    private var startedAtMillis: Long = 0
    private var active = false

    val currentTrackId: String? get() = trackId
    val accumulatedMs: Long get() = playedMs

    fun start(trackId: String, durationMs: Long?, nowMillis: Long, positionMs: Long = 0) {
        this.trackId = trackId
        this.durationMs = durationMs?.takeIf { it > 0 }
        playedMs = 0
        lastPositionMs = positionMs.coerceAtLeast(0)
        lastTickMillis = nowMillis
        startedAtMillis = nowMillis
        active = true
    }

    /** Report the player's current position and whether it is actively playing. */
    fun tick(positionMs: Long, isPlaying: Boolean, nowMillis: Long) {
        if (!active) return
        val delta = (nowMillis - lastTickMillis).coerceAtLeast(0)
        val positionDelta = positionMs - lastPositionMs
        if (isPlaying && positionDelta >= 0 && positionDelta <= delta + maxSeekGapMs) {
            playedMs += delta
        }
        lastPositionMs = positionMs.coerceAtLeast(0)
        lastTickMillis = nowMillis
    }

    /**
     * Finish the current track. Returns an event only when the local policy says it
     * is worth reporting; the server remains the final authority.
     */
    fun finish(
        endedNaturally: Boolean,
        nowMillis: Long,
        factory: PlayEventFactory,
        force: Boolean = false,
    ): PendingPlay? {
        val id = trackId ?: return null
        val elapsed = playedMs
        active = false
        trackId = null
        val completion = completionFor(endedNaturally, elapsed, durationMs)
        if (!force && !policy.qualifies(elapsed, durationMs)) return null
        if (completion == PlayCompletion.UNKNOWN && elapsed <= 0) return null
        return factory.create(id, elapsed, completion).copy(occurredAtMillis = startedAtMillis.takeIf { it > 0 } ?: nowMillis)
    }

    fun cancel() {
        active = false
        trackId = null
        playedMs = 0
    }

    fun isActive(): Boolean = active

    /**
     * Whether this occurrence has crossed the local scrobble policy threshold.
     *
     * The admin presence indicator uses this only to know when to refresh its
     * threshold status; it never turns presence into a play report. The terminal
     * play event is still created by [finish] when the occurrence ends.
     */
    fun hasReachedThreshold(): Boolean =
        active && policy.qualifies(playedMs, durationMs)
}
