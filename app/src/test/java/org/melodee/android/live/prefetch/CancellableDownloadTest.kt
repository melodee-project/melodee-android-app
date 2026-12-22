package org.melodee.android.live.prefetch

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CancellableDownloadTest {
    @Test fun `cancellation invokes the blocked writer cancel while it is still running`() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val job = async(Dispatchers.Default) {
            executeCancellableDownload(
                cache = {
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                },
                cancel = {
                    cancelled.countDown()
                    release.countDown()
                },
                close = { closed.countDown() },
            )
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertTrue("writer.cancel was not called promptly", cancelled.await(2, TimeUnit.SECONDS))
        assertTrue("data source was not closed", closed.await(2, TimeUnit.SECONDS))
        assertTrue(job.isCancelled)
    }

    @Test fun `a completed download is not cancelled`() = runBlocking {
        val cancelled = AtomicBoolean(false)
        val closed = AtomicBoolean(false)
        executeCancellableDownload(
            cache = { },
            cancel = { cancelled.set(true) },
            close = { closed.set(true) },
        )
        assertFalse(cancelled.get())
        assertTrue(closed.get())
    }
}
