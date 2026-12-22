package org.melodee.android.live.prefetch

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs a blocking cache writer while giving coroutine cancellation a way to interrupt
 * it. A completion handler on the blocked job would run only after the blocking call
 * returned, so a sibling watcher performs the cancel as soon as the parent cancels.
 */
internal suspend fun executeCancellableDownload(
    cache: () -> Unit,
    cancel: () -> Unit,
    close: () -> Unit,
) {
    val finished = AtomicBoolean(false)
    val closed = AtomicBoolean(false)
    fun closeOnce() {
        if (closed.compareAndSet(false, true)) close()
    }
    coroutineScope {
        val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!finished.get()) {
                    try {
                        cancel()
                    } catch (_: Exception) {
                        // Continue to close the transport even if writer cancellation fails.
                    }
                    closeOnce()
                }
            }
        }
        try {
            withContext(Dispatchers.IO) { cache() }
        } catch (error: Throwable) {
            currentCoroutineContext().ensureActive()
            throw error
        } finally {
            finished.set(true)
            watcher.cancel()
            closeOnce()
        }
    }
}
