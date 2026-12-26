package org.melodee.core.paging

import org.junit.Assert.assertEquals
import org.junit.Test

class ServerPageLimitsTest {
    @Test fun `legacy servers keep the historical bounds`() {
        val limits = ServerPageLimits.fromCapabilities(defaultPageSize = 0, maxPageSize = 0)
        assertEquals(25, limits.defaultPageSize)
        assertEquals(100, limits.maxPageSize)
        assertEquals(25, limits.limit(25))
    }

    @Test fun `a lowered server maximum caps a larger client request`() {
        val limits = ServerPageLimits.fromCapabilities(defaultPageSize = 10, maxPageSize = 10)
        assertEquals(10, limits.limit(25))
        assertEquals(7, limits.limit(7))
        assertEquals(1, limits.limit(0))
    }

    @Test fun `a larger server maximum does not enlarge the client local cap`() {
        val limits = ServerPageLimits.fromCapabilities(defaultPageSize = 500, maxPageSize = 1_000)
        assertEquals(100, limits.limit(100))
        assertEquals(25, limits.limit(25))
        assertEquals(50, limits.limit(50, localCap = 50))
    }

    @Test fun `malformed bounds are sanitized`() {
        val limits = ServerPageLimits.fromCapabilities(defaultPageSize = 500, maxPageSize = -3)
        assertEquals(100, limits.maxPageSize)
        assertEquals(25, limits.defaultPageSize)
        assertEquals(100, ServerPageLimits.fromCapabilities(900, 2_000).maxPageSize)
    }
}
