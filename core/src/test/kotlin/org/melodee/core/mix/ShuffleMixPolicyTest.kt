package org.melodee.core.mix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShuffleMixPolicyTest {
    @Test
    fun `a page of one hundred refills at the ninetieth track`() {
        assertFalse(extend(itemCount = 100, index = 88))
        assertTrue(extend(itemCount = 100, index = 89))
    }

    @Test
    fun `longer queues keep a ten percent lookahead`() {
        assertFalse(extend(itemCount = 200, index = 178))
        assertTrue(extend(itemCount = 200, index = 179))
        assertTrue(extend(itemCount = 500, index = 449))
    }

    @Test
    fun `short queues retain ten tracks of lookahead`() {
        assertTrue(extend(itemCount = 20, index = 9))
        assertFalse(extend(itemCount = 30, index = 10))
    }

    @Test
    fun `exhaustion repeat in-flight and backoff suppress requests`() {
        assertFalse(extend(itemCount = 100, index = 99, exhausted = true))
        assertFalse(extend(itemCount = 100, index = 99, repeatActive = true))
        assertFalse(extend(itemCount = 100, index = 99, inFlight = true))
        assertFalse(extend(itemCount = 100, index = 99, nowMillis = 1_000, retryAtMillis = 2_000))
    }

    @Test
    fun `invalid queue positions never trigger a request`() {
        assertFalse(extend(itemCount = 0, index = 0))
        assertFalse(extend(itemCount = 100, index = -1))
        assertFalse(extend(itemCount = 100, index = 100))
    }

    @Test
    fun `retry backoff is bounded`() {
        assertEquals(15_000L, ShuffleMixPolicy.retryDelayMillis(0))
        assertEquals(30_000L, ShuffleMixPolicy.retryDelayMillis(1))
        assertEquals(120_000L, ShuffleMixPolicy.retryDelayMillis(3))
        assertEquals(120_000L, ShuffleMixPolicy.retryDelayMillis(99))
    }

    private fun extend(
        itemCount: Int,
        index: Int,
        exhausted: Boolean = false,
        repeatActive: Boolean = false,
        inFlight: Boolean = false,
        nowMillis: Long = 0,
        retryAtMillis: Long = 0,
    ): Boolean = ShuffleMixPolicy.shouldExtend(
        itemCount = itemCount,
        effectiveIndex = index,
        repeatActive = repeatActive,
        exhausted = exhausted,
        inFlight = inFlight,
        nowMillis = nowMillis,
        retryAtMillis = retryAtMillis,
    )
}
