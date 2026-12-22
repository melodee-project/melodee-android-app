package org.melodee.core.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayReportingTest {
    private val policy = PlayReportingPolicy(revision = 1, minimumPlayedMs = 30_000, minimumFractionBasisPoints = 5_000)

    @Test
    fun `qualification requires the server threshold and fraction`() {
        assertFalse(policy.qualifies(29_999, 200_000))
        assertTrue(policy.qualifies(30_000, 60_000))
        assertTrue(policy.qualifies(100_000, 200_000))
        assertFalse(policy.qualifies(99_999, 200_000))
        // Unknown duration: only the absolute threshold applies.
        assertTrue(policy.qualifies(30_000, null))
        assertFalse(policy.qualifies(0, 200_000))
    }

    @Test
    fun `completion distinguishes natural end, skip and interruption`() {
        assertEquals(PlayCompletion.COMPLETED, completionFor(true, 200_000, 200_000))
        assertEquals(PlayCompletion.COMPLETED, completionFor(false, 195_000, 200_000))
        assertEquals(PlayCompletion.SKIPPED, completionFor(false, 5_000, 200_000))
        assertEquals(PlayCompletion.INTERRUPTED, completionFor(false, 60_000, 200_000))
        assertEquals(PlayCompletion.UNKNOWN, completionFor(false, 0, 200_000))
    }

    @Test
    fun `a tracker counts only while the player is playing`() {
        val tracker = PlaySessionTracker(policy)
        tracker.start("track-1", durationMs = 200_000, nowMillis = 0)
        tracker.tick(positionMs = 1_000, isPlaying = true, nowMillis = 1_000)
        assertEquals(1_000, tracker.accumulatedMs)
        tracker.tick(positionMs = 1_000, isPlaying = false, nowMillis = 30_000) // paused
        assertEquals(1_000, tracker.accumulatedMs)
        tracker.tick(positionMs = 2_000, isPlaying = true, nowMillis = 31_000)
        assertEquals(2_000, tracker.accumulatedMs)
    }

    @Test
    fun `a seek does not inflate listened time`() {
        val tracker = PlaySessionTracker(policy)
        tracker.start("track-1", durationMs = 200_000, nowMillis = 0)
        tracker.tick(positionMs = 1_000, isPlaying = true, nowMillis = 1_000)
        tracker.tick(positionMs = 150_000, isPlaying = true, nowMillis = 2_000) // jump forward
        assertEquals(1_000, tracker.accumulatedMs)
    }

    @Test
    fun `tracker exposes threshold crossing for presence only`() {
        val tracker = PlaySessionTracker(policy)
        tracker.start("track-1", durationMs = 200_000, nowMillis = 0)
        tracker.tick(positionMs = 29_000, isPlaying = true, nowMillis = 29_000)
        assertFalse(tracker.hasReachedThreshold())
        tracker.tick(positionMs = 100_000, isPlaying = true, nowMillis = 100_000)
        assertTrue(tracker.hasReachedThreshold())
        tracker.cancel()
        assertFalse(tracker.hasReachedThreshold())
    }

    @Test
    fun `finish emits nothing below the threshold`() {
        val tracker = PlaySessionTracker(policy)
        tracker.start("track-1", durationMs = 200_000, nowMillis = 0)
        tracker.tick(positionMs = 5_000, isPlaying = true, nowMillis = 5_000)
        val factory = PlayEventFactory(idGenerator = { "event-1" }, nowMillis = { 10L })
        assertNull(tracker.finish(endedNaturally = false, nowMillis = 6_000, factory = factory))
    }

    @Test
    fun `finish emits one idempotent event above the threshold`() {
        val tracker = PlaySessionTracker(policy)
        tracker.start("track-1", durationMs = 200_000, nowMillis = 0)
        tracker.tick(positionMs = 120_000, isPlaying = true, nowMillis = 120_000)
        val factory = PlayEventFactory(idGenerator = { "event-1" }, nowMillis = { 999L })
        val play = tracker.finish(endedNaturally = false, nowMillis = 121_000, factory = factory)
        assertNotNull(play)
        assertEquals("event-1", play!!.eventId)
        assertEquals("track-1", play.trackId)
        assertEquals(120_000, play.playedMs)
        assertEquals(PlayCompletion.INTERRUPTED, play.completion)
        // The occurrence instant falls back to the finish time when the start was 0.
        assertEquals(121_000L, play.occurredAtMillis)
        // Finishing twice cannot produce a second event.
        assertNull(tracker.finish(endedNaturally = true, nowMillis = 122_000, factory = factory))
    }

    @Test
    fun `event identities are distinct for distinct plays`() {
        val factory = PlayEventFactory()
        val first = factory.create("track-1", 40_000, PlayCompletion.SKIPPED)
        val second = factory.create("track-1", 40_000, PlayCompletion.SKIPPED)
        assertTrue(first.eventId != second.eventId)
    }
}
