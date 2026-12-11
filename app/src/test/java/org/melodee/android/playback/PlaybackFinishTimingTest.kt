package org.melodee.android.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.melodee.core.report.PlayEventFactory
import org.melodee.core.report.PlaySessionTracker

class PlaybackFinishTimingTest {
    @Test
    fun `a transition already on the next item is not sampled for the finished track`() {
        assertFalse(shouldSampleOnFinish(currentTrackId = "track-b", trackedTrackId = "track-a"))
        assertFalse(shouldSampleOnFinish(currentTrackId = null, trackedTrackId = "track-a"))
        assertTrue(shouldSampleOnFinish(currentTrackId = "track-a", trackedTrackId = "track-a"))
    }

    @Test
    fun `the finished event keeps the tracked id even when the player has moved on`() {
        val tracker = PlaySessionTracker()
        tracker.start(trackId = "track-a", durationMs = 60_000, nowMillis = 0)
        tracker.tick(positionMs = 45_000, isPlaying = true, nowMillis = 45_000)

        val event = tracker.finish(
            endedNaturally = true,
            nowMillis = 45_001,
            factory = PlayEventFactory(idGenerator = { "event-1" }, nowMillis = { 45_001 }),
        )

        assertNotNull(event)
        assertEquals("track-a", event?.trackId)
    }
}
