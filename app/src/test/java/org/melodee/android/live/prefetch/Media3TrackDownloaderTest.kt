package org.melodee.android.live.prefetch

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Media3TrackDownloaderTest {
    @Test fun `unknown content length is bounded by bytes actually cached`() {
        assertFalse(exceedsDownloadBudget(requestLength = -1L, bytesCached = 100L, maxBytes = 100L))
        assertTrue(exceedsDownloadBudget(requestLength = -1L, bytesCached = 101L, maxBytes = 100L))
    }

    @Test fun `known content length uses the declared request length`() {
        assertFalse(exceedsDownloadBudget(requestLength = 100L, bytesCached = 100L, maxBytes = 100L))
        assertTrue(exceedsDownloadBudget(requestLength = 101L, bytesCached = 0L, maxBytes = 100L))
    }
}
