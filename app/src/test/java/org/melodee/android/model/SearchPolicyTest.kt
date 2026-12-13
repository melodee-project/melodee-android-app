package org.melodee.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPolicyTest {
    @Test
    fun `queries are trimmed before comparison`() {
        assertEquals("abba", SearchPolicy.normalize("  abba  "))
        assertEquals("", SearchPolicy.normalize("   "))
    }

    @Test
    fun `one character is not sent to the server`() {
        assertFalse(SearchPolicy.isSearchable(""))
        assertFalse(SearchPolicy.isSearchable(" "))
        assertFalse(SearchPolicy.isSearchable("a"))
        assertFalse(SearchPolicy.isSearchable(" a "))
    }

    @Test
    fun `two characters are searchable`() {
        assertTrue(SearchPolicy.isSearchable("ab"))
        assertTrue(SearchPolicy.isSearchable(" ab "))
        assertTrue(SearchPolicy.isSearchable("Björk"))
    }

    @Test
    fun `the debounce stays at the reviewed four hundred milliseconds`() {
        assertEquals(400L, SearchPolicy.DEBOUNCE_MS)
    }
}
