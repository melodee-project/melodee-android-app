package org.melodee.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecoveryPolicyTest {
    private val policy = PlaybackRecoveryPolicy()

    @Test fun `authentication errors never retry or skip`() {
        for (facts in listOf(
            PlaybackFailureFacts(httpStatus = 401),
            PlaybackFailureFacts(httpStatus = 403),
            PlaybackFailureFacts(authenticationFailure = true),
        )) {
            val decision = fail(facts, hasNext = true)
            assertEquals(RecoveryActionKind.STOP, decision.action.kind)
            assertEquals(0, decision.state.consecutiveSkippedFailures)
            assertFalse(decision.action.reloadFromStart)
        }
    }

    @Test fun `an asset change reloads once from the start`() {
        val first = fail(PlaybackFailureFacts(assetChanged = true), hasNext = true)
        assertEquals(RecoveryActionKind.RETRY, first.action.kind)
        assertTrue(first.action.reloadFromStart)
        assertEquals(0L, first.action.delayMillis)
        assertTrue(first.state.assetReloadUsed)

        val second = policy.onFailure(
            first.state,
            PlaybackFailureFacts(httpStatus = 416),
            "track-a",
            playWhenReady = true,
            networkAvailable = true,
            hasNext = true,
        )
        assertEquals(RecoveryActionKind.SKIP_NEXT, second.action.kind)
        assertEquals(1, second.state.consecutiveSkippedFailures)
    }

    @Test fun `transient errors use the bounded backoff and then skip`() {
        val expected = listOf(2_000L, 5_000L, 10_000L, 20_000L, 30_000L)
        var state = PlaybackRecoveryState(occurrenceId = "track-a")
        for (delay in expected) {
            val decision = policy.onFailure(
                state,
                PlaybackFailureFacts(networkOrIoFailure = true),
                "track-a",
                playWhenReady = true,
                networkAvailable = true,
                hasNext = true,
            )
            assertEquals(RecoveryActionKind.RETRY, decision.action.kind)
            assertEquals(delay, decision.action.delayMillis)
            state = decision.state
        }
        val exhausted = policy.onFailure(
            state,
            PlaybackFailureFacts(httpStatus = 503),
            "track-a",
            playWhenReady = true,
            networkAvailable = true,
            hasNext = true,
        )
        assertEquals(RecoveryActionKind.SKIP_NEXT, exhausted.action.kind)
    }

    @Test fun `offline retries wait for network without consuming attempts`() {
        val waiting = policy.onFailure(
            PlaybackRecoveryState(),
            PlaybackFailureFacts(networkOrIoFailure = true),
            "track-a",
            playWhenReady = true,
            networkAvailable = false,
            hasNext = true,
        )
        assertEquals(RecoveryActionKind.WAIT_FOR_NETWORK, waiting.action.kind)
        assertEquals(0, waiting.state.transientAttempts)
        assertTrue(waiting.state.waitingForNetwork)

        val regained = policy.onNetworkRegained(waiting.state, "track-a", playWhenReady = true)
        assertEquals(RecoveryActionKind.RETRY, regained?.action?.kind)
        assertEquals(0L, regained?.action?.delayMillis)
        assertFalse(regained!!.state.waitingForNetwork)
    }

    @Test fun `network loss before a scheduled retry enters waiting`() {
        val retry = fail(PlaybackFailureFacts(networkOrIoFailure = true))
        val waiting = policy.onNetworkLost(retry.state, "track-a")
        assertTrue(waiting!!.waitingForNetwork)
        assertNull(policy.onNetworkLost(PlaybackRecoveryState(), "track-a"))
    }

    @Test fun `user pause suppresses every automatic action`() {
        val decision = policy.onFailure(
            PlaybackRecoveryState(),
            PlaybackFailureFacts(httpStatus = 404),
            "track-a",
            playWhenReady = false,
            networkAvailable = true,
            hasNext = true,
        )
        assertEquals(RecoveryActionKind.STOP, decision.action.kind)
        assertEquals(0, decision.state.consecutiveSkippedFailures)
    }

    @Test fun `permanent track failures auto skip to the cap and then stop`() {
        var state = PlaybackRecoveryState()
        for (attempt in 1..5) {
            val decision = policy.onFailure(
                state,
                PlaybackFailureFacts(httpStatus = 404),
                "track-$attempt",
                playWhenReady = true,
                networkAvailable = true,
                hasNext = true,
            )
            assertEquals(RecoveryActionKind.SKIP_NEXT, decision.action.kind)
            assertEquals(attempt, decision.state.consecutiveSkippedFailures)
            state = decision.state
        }
        val capped = policy.onFailure(
            state,
            PlaybackFailureFacts(formatOrDecoderFailure = true),
            "track-6",
            playWhenReady = true,
            networkAvailable = true,
            hasNext = true,
        )
        assertEquals(RecoveryActionKind.STOP, capped.action.kind)
        assertEquals(5, capped.state.consecutiveSkippedFailures)
    }

    @Test fun `no next item stops instead of skipping`() {
        val decision = fail(PlaybackFailureFacts(httpStatus = 410), hasNext = false)
        assertEquals(RecoveryActionKind.STOP, decision.action.kind)
    }

    @Test fun `ready and playing resets retry and skip limits`() {
        val state = PlaybackRecoveryState(
            occurrenceId = "track-a",
            transientAttempts = 3,
            assetReloadUsed = true,
            waitingForNetwork = true,
            consecutiveSkippedFailures = 4,
        )
        val reset = policy.onReadyAndPlaying(state)
        assertEquals(0, reset.transientAttempts)
        assertFalse(reset.assetReloadUsed)
        assertFalse(reset.waitingForNetwork)
        assertEquals(0, reset.consecutiveSkippedFailures)
    }

    @Test fun `track changes reset per-track limits but retain the skip streak`() {
        val reset = policy.onTrackChanged(
            PlaybackRecoveryState(
                occurrenceId = "old",
                transientAttempts = 2,
                assetReloadUsed = true,
                consecutiveSkippedFailures = 3,
            ),
            "new",
        )
        assertEquals("new", reset.occurrenceId)
        assertEquals(0, reset.transientAttempts)
        assertFalse(reset.assetReloadUsed)
        assertEquals(3, reset.consecutiveSkippedFailures)
    }

    @Test fun `unknown failures stop rather than consuming the queue`() {
        val decision = fail(PlaybackFailureFacts())
        assertEquals(RecoveryActionKind.STOP, decision.action.kind)
    }

    @Test fun `classification covers the server and decoder status families`() {
        assertEquals(PlaybackFailureKind.AUTHENTICATION, policy.classify(PlaybackFailureFacts(httpStatus = 403)))
        assertEquals(PlaybackFailureKind.ASSET_CHANGED, policy.classify(PlaybackFailureFacts(httpStatus = 416)))
        assertEquals(PlaybackFailureKind.TRANSIENT, policy.classify(PlaybackFailureFacts(httpStatus = 500)))
        assertEquals(PlaybackFailureKind.TRANSIENT, policy.classify(PlaybackFailureFacts(httpStatus = 429)))
        assertEquals(PlaybackFailureKind.TRACK_UNRECOVERABLE, policy.classify(PlaybackFailureFacts(httpStatus = 410)))
        assertEquals(PlaybackFailureKind.TRACK_UNRECOVERABLE, policy.classify(PlaybackFailureFacts(formatOrDecoderFailure = true)))
    }

    private fun fail(
        facts: PlaybackFailureFacts,
        hasNext: Boolean = true,
    ): RecoveryDecision = policy.onFailure(
        PlaybackRecoveryState(),
        facts,
        "track-a",
        playWhenReady = true,
        networkAvailable = true,
        hasNext = hasNext,
    )
}
