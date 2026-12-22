package org.melodee.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.melodee.android.model.albumRuntimeLabel

class AlbumPresentationTest {
    @Test
    fun `album runtime uses hours and minutes`() {
        assertEquals("42 min", albumRuntimeLabel(42 * 60_000L, 10, 10))
        assertEquals("1 hr", albumRuntimeLabel(60 * 60_000L, 10, 10))
        assertEquals("1 hr 15 min", albumRuntimeLabel(75 * 60_000L, 10, 10))
    }

    @Test
    fun `partial runtime is marked as a lower bound`() {
        assertEquals("42 min+", albumRuntimeLabel(42 * 60_000L, 8, 10))
        assertEquals("42 min+", albumRuntimeLabel(42 * 60_000L, 0, 10))
    }

    @Test
    fun `missing runtime is not invented`() {
        assertNull(albumRuntimeLabel(null, 0, 10))
        assertNull(albumRuntimeLabel(0L, 0, 10))
        assertNull(albumRuntimeLabel(-1L, 0, 10))
    }
}
