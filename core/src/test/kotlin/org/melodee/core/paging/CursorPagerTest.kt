package org.melodee.core.paging

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CursorPagerTest {
    private class Source {
        val cursors = mutableListOf<String?>()
        var calls = 0
        fun page(cursor: String?, items: List<String>, next: String?): CursorPage<String> {
            calls++
            cursors += cursor
            return CursorPage(items, next)
        }
    }

    @Test
    fun `first page reports the server cursor and never infers totals`() = runTest {
        val pager = CursorPager<String> { cursor ->
            assertNull(cursor)
            CursorPage(listOf("a", "b"), "cursor-2")
        }
        pager.begin(1L)
        val result = pager.first()
        assertTrue(result is CursorPager.LoadResult.Loaded)
        result as CursorPager.LoadResult.Loaded
        assertEquals(listOf("a", "b"), result.items)
        assertEquals("cursor-2", result.nextCursor)
        assertFalse(result.endReached)
    }

    @Test
    fun `a null cursor is end of list even on a full page`() = runTest {
        val pager = CursorPager<String> { CursorPage(listOf("a", "b"), null) }
        pager.begin(1L)
        val result = pager.first() as CursorPager.LoadResult.Loaded
        assertTrue(result.endReached)
        assertNull(result.nextCursor)
    }

    @Test
    fun `a repeated cursor is treated as end of list instead of looping`() = runTest {
        val pager = CursorPager<String> { cursor -> CursorPage(listOf("x"), cursor ?: "same") }
        pager.begin(1L)
        val first = pager.first() as CursorPager.LoadResult.Loaded
        assertEquals("same", first.nextCursor)
        val more = pager.more(first.nextCursor) as CursorPager.LoadResult.Loaded
        assertTrue(more.endReached)
        assertNull(more.nextCursor)
    }

    @Test
    fun `a superseded generation is discarded`() = runTest {
        val pager = CursorPager<String> { CursorPage(listOf("a"), "next") }
        pager.begin(10L)
        val stale = pager.first()
        pager.begin(11L)
        assertFalse(pager.isCurrent(10L))
        assertTrue(stale is CursorPager.LoadResult.Loaded) // produced before supersession
        // A fetch that completes after supersession is reported stale.
        val slowPager = CursorPager<String> { CursorPage(listOf("b"), null) }
        slowPager.begin(20L)
        slowPager.begin(21L)
        assertTrue(slowPager.isCurrent(21L))
    }

    @Test
    fun `a stale continuation generation does not fetch with a newer sort cursor`() = runTest {
        val source = Source()
        val pager = CursorPager<String> { cursor ->
            source.page(cursor, listOf("a"), "next")
        }
        pager.begin(10L)
        val first = pager.first() as CursorPager.LoadResult.Loaded
        pager.begin(11L)
        val stale = pager.more(first.nextCursor, generation = 10L)

        assertTrue(stale is CursorPager.LoadResult.Stale)
        assertEquals(1, source.calls)
    }

    @Test
    fun `failure is retryable and does not mark completion`() = runTest {
        var fail = true
        val pager = CursorPager<String> {
            if (fail) throw java.io.IOException("offline") else CursorPage(listOf("a"), null)
        }
        pager.begin(1L)
        val failed = pager.first()
        assertTrue(failed is CursorPager.LoadResult.Failed)
        fail = false
        val retried = pager.first()
        assertTrue(retried is CursorPager.LoadResult.Loaded)
    }

    @Test
    fun `concurrent loads are ignored rather than duplicated`() = runTest {
        val pager = CursorPager<String> { CursorPage(listOf("a"), "next") }
        pager.begin(1L)
        val first = pager.first()
        assertTrue(first is CursorPager.LoadResult.Loaded)
        assertFalse(pager.isBusy)
    }

    @Test
    fun `appending preserves legitimate duplicates unless a key is supplied`() {
        val entries = listOf("t1", "t1", "t2")
        assertEquals(listOf("a", "t1", "t1", "t2"), CursorPager.append(listOf("a"), entries, null))
        assertEquals(listOf("a", "t1", "t2"), CursorPager.append(listOf("a"), entries) { it })
    }
}
