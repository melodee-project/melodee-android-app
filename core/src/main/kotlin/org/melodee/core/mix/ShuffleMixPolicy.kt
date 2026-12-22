package org.melodee.core.mix

/** Media3-independent playback phase used by the Shuffle Mix refill decision. */
enum class ShuffleMixPlaybackPhase { IDLE, BUFFERING, READY, ENDED }

/**
 * When the playback service should ask for the next page of a paged Shuffle Mix.
 *
 * The mix starts with one server page (at most 100 Tracks). A refill is due once
 * the listener has consumed 90% of the current queue, with at least ten Tracks of
 * lookahead for short queues. The queue itself remains the source of truth; this
 * policy only decides whether a request is due.
 *
 * Refilling is driven by play intent, not by `Player.isPlaying`: ExoPlayer reports
 * `isPlaying == false` while buffering a skip, and it has no active playback at
 * `STATE_ENDED` even though the listener still expects the queue to continue.
 */
object ShuffleMixPolicy {
    const val MIN_LOOKAHEAD = 10
    const val MAX_EMPTY_CURSOR_PAGES = 5
    const val MAX_EMPTY_RANDOM_BATCHES = 5

    fun shouldExtend(
        itemCount: Int,
        effectiveIndex: Int,
        repeatActive: Boolean,
        exhausted: Boolean,
        inFlight: Boolean,
        nowMillis: Long,
        retryAtMillis: Long,
        playWhenReady: Boolean,
        phase: ShuffleMixPlaybackPhase,
    ): Boolean {
        if (itemCount <= 0 || effectiveIndex !in 0 until itemCount) return false
        if (!playWhenReady || phase == ShuffleMixPlaybackPhase.IDLE) return false
        if (repeatActive || exhausted || inFlight || nowMillis < retryAtMillis) return false
        val remaining = itemCount - effectiveIndex - 1
        val lookahead = maxOf(MIN_LOOKAHEAD, itemCount / 10)
        return remaining <= lookahead
    }

    /** Bounded guard for cursor pages that only contain already-seen/disliked tracks. */
    fun shouldContinueAfterEmptyCursorPage(emptyPages: Int, nextCursor: String?): Boolean =
        nextCursor != null && emptyPages < MAX_EMPTY_CURSOR_PAGES

    /** A cursorless random source has no server completion signal. */
    fun shouldContinueAfterEmptyRandomBatch(emptyBatches: Int): Boolean =
        emptyBatches < MAX_EMPTY_RANDOM_BATCHES

    /** Bounded exponential backoff for a failed page; never a playback error. */
    fun retryDelayMillis(attempt: Int): Long {
        val shift = attempt.coerceIn(0, 3)
        return (15_000L shl shift).coerceAtMost(120_000L)
    }
}
