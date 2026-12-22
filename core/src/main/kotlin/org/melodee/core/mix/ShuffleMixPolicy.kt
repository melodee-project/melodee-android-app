package org.melodee.core.mix

/**
 * When the playback service should ask for the next page of a paged Shuffle Mix.
 *
 * The mix starts with one server page (at most 100 Tracks). A refill is due once
 * the listener has consumed 90% of the current queue, with at least ten Tracks of
 * lookahead for short queues. The queue itself remains the source of truth; this
 * policy only decides whether a request is due.
 */
object ShuffleMixPolicy {
    const val MIN_LOOKAHEAD = 10

    fun shouldExtend(
        itemCount: Int,
        effectiveIndex: Int,
        repeatActive: Boolean,
        exhausted: Boolean,
        inFlight: Boolean,
        nowMillis: Long,
        retryAtMillis: Long,
    ): Boolean {
        if (itemCount <= 0 || effectiveIndex !in 0 until itemCount) return false
        if (repeatActive || exhausted || inFlight || nowMillis < retryAtMillis) return false
        val remaining = itemCount - effectiveIndex - 1
        val lookahead = maxOf(MIN_LOOKAHEAD, itemCount / 10)
        return remaining <= lookahead
    }

    /** Bounded exponential backoff for a failed page; never a playback error. */
    fun retryDelayMillis(attempt: Int): Long {
        val shift = attempt.coerceIn(0, 3)
        return (15_000L shl shift).coerceAtMost(120_000L)
    }
}
