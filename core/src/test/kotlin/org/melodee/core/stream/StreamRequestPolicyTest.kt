package org.melodee.core.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRequestPolicyTest {
    @Test
    fun `every connection carries a bearer and no browser headers`() {
        val plan = StreamRequestPolicy.plan(bearer = "credential", position = 0, knownValidator = null)
        assertEquals("Bearer credential", plan.headers[StreamRequestPolicy.HEADER_AUTHORIZATION])
        assertEquals("*/*", plan.headers[StreamRequestPolicy.HEADER_ACCEPT])
        assertFalse(plan.headers.keys.any { it.startsWith("Sec-Fetch", ignoreCase = true) })
        assertFalse(plan.headers.containsKey("Origin"))
        assertNull(plan.sentValidator)
        assertFalse(plan.requestedRange)
    }

    @Test
    fun `a resumed range sends If-Range only when a strong validator is known`() {
        val known = StreamRequestPolicy.plan(
            bearer = "c", position = 4096, knownValidator = "\"sha256:abc\"",
        )
        assertTrue(known.requestedRange)
        assertEquals("\"sha256:abc\"", known.headers[StreamRequestPolicy.HEADER_IF_RANGE])
        assertEquals("\"sha256:abc\"", known.sentValidator)

        val unknown = StreamRequestPolicy.plan(bearer = "c", position = 4096, knownValidator = null)
        assertTrue(unknown.requestedRange)
        assertFalse(unknown.headers.containsKey(StreamRequestPolicy.HEADER_IF_RANGE))
        assertNull(unknown.sentValidator)
    }

    @Test
    fun `a first connection never sends If-Range`() {
        val plan = StreamRequestPolicy.plan(
            bearer = "c", position = 0, knownValidator = "\"sha256:abc\"",
        )
        assertFalse(plan.headers.containsKey(StreamRequestPolicy.HEADER_IF_RANGE))
    }

    @Test
    fun `a changed response validator is detected`() {
        assertEquals(
            StreamResponseCheck.AssetChanged,
            StreamRequestPolicy.check("\"sha256:old\"", "\"sha256:new\""),
        )
        assertEquals(
            StreamResponseCheck.Consistent("\"sha256:old\""),
            StreamRequestPolicy.check("\"sha256:old\"", "\"sha256:old\""),
        )
        // The server may omit the validator; absence is not evidence of a change.
        assertEquals(
            StreamResponseCheck.Consistent(null),
            StreamRequestPolicy.check("\"sha256:old\"", null),
        )
    }
}
