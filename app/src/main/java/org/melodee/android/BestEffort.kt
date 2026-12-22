package org.melodee.android

import kotlinx.coroutines.CancellationException

/**
 * Run a best-effort action whose failure must not escape.
 *
 * Used for cleanup and fallback work, where a secondary failure must not hide the
 * primary outcome. Cancellation remains observable through [ignoreFailureSuspend].
 */
internal inline fun ignoreFailure(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
        // Intentionally ignored: this action is best effort.
    }
}

/** Suspend [ignoreFailure] variant that still propagates cooperative cancellation. */
internal suspend inline fun ignoreFailureSuspend(crossinline block: suspend () -> Unit) {
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        // Intentionally ignored: this action is best effort.
    }
}
