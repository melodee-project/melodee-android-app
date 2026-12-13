package org.melodee.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePlaybackTest {
    @Test
    fun `typed slots are preferred over the raw sentence`() {
        val query = VoiceQuery.fromSearch(
            "Rosalindas Eyes by Billy Joel",
            mapOf(
                VoiceQuery.EXTRA_TITLE to "Rosalinda's Eyes",
                VoiceQuery.EXTRA_ARTIST to "Billy Joel",
                VoiceQuery.EXTRA_FOCUS to "vnd.android.cursor.item/audio",
            ),
        )

        assertEquals("Rosalinda's Eyes", query.title)
        assertEquals("Billy Joel", query.artist)
        assertEquals(VoiceFocus.TRACK, query.focus)
        assertTrue(query.hasTitle)
    }

    @Test
    fun `an unstructured title by artist sentence is split`() {
        val query = VoiceQuery.fromSearch("Rosalindas Eyes by Billy Joel")

        assertEquals("Rosalindas Eyes", query.title)
        assertEquals("Billy Joel", query.artist)
        assertEquals(VoiceFocus.UNKNOWN, query.focus)
    }

    @Test
    fun `the retired ask app to invocation is tolerated`() {
        val query = VoiceQuery.fromSearch("ask Melodee to play my favorites")
        assertEquals("my favorites", query.title)
        assertNull(query.artist)
    }

    @Test
    fun `a trailing on app phrase is removed`() {
        val query = VoiceQuery.fromSearch("play my favorites on Melodee")
        assertEquals("my favorites", query.title)
        assertNull(query.artist)
    }

    @Test
    fun `a title containing by is not split when both sides are single words`() {
        val query = VoiceQuery.fromSearch("Stand by Me")
        assertEquals("Stand by Me", query.title)
        assertNull(query.artist)
    }

    @Test
    fun `artist focus keeps the name out of the title slot`() {
        val query = VoiceQuery.fromSearch(
            "Billy Joel",
            mapOf(
                VoiceQuery.EXTRA_TITLE to "Billy Joel",
                VoiceQuery.EXTRA_FOCUS to "vnd.android.cursor.item/artist",
            ),
        )

        assertNull(query.title)
        assertEquals("Billy Joel", query.artist)
        assertEquals(VoiceFocus.ARTIST, query.focus)
    }

    @Test
    fun `apostrophes accent marks and case normalize together`() {
        assertEquals("rosalindas eyes", VoiceText.normalize("Rosalinda's Eyes"))
        assertEquals("rosalindas eyes", VoiceText.normalize("Rosalindas Eyes"))
        assertEquals("beyonce", VoiceText.normalize("Beyoncé"))
        assertEquals("ac dc", VoiceText.normalize("AC/DC"))
    }

    @Test
    fun `spoken punctuation noise still produces a usable server term`() {
        val terms = VoiceText.searchTerms("Rosalindas Eyes")

        assertTrue(terms.contains("Rosalindas Eyes"))
        assertTrue(terms.contains("rosalindas"))
        assertTrue(terms.contains("rosalinda"))
    }

    @Test
    fun `exact title and artist beat a title collision`() {
        val request = VoiceQuery(title = "Rosalinda's Eyes", artist = "Billy Joel")

        assertEquals(100, VoiceText.titleScore("Rosalinda's Eyes", request.title))
        assertEquals(30, VoiceText.artistScore("Billy Joel", request.artist))
        assertTrue(
            VoiceText.totalScore("Rosalinda's Eyes", "Billy Joel", request) >
                VoiceText.totalScore("Rosalinda's Eyes", "Another Artist", request),
        )
    }

    @Test
    fun `a title-only request does not add an artist mismatch`() {
        val request = VoiceQuery(title = "Yesterday")
        assertEquals(0, VoiceText.artistScore("The Beatles", request.artist))
        assertEquals(100, VoiceText.titleScore("Yesterday", request.title))
    }

    @Test
    fun `query extra is used when the search query is blank`() {
        val query = VoiceQuery.fromSearch("", mapOf(VoiceQuery.EXTRA_QUERY to "Piano Man by Billy Joel"))
        assertEquals("Piano Man", query.title)
        assertEquals("Billy Joel", query.artist)
    }

    @Test
    fun `blank requests are empty`() {
        assertTrue(VoiceQuery.fromSearch(null).isEmpty)
        assertTrue(VoiceQuery.fromSearch("   ").isEmpty)
        assertFalse(VoiceQuery.fromSearch("music").isEmpty)
    }

    @Test
    fun `play prefix is removed from an unstructured query`() {
        val query = VoiceQuery.fromSearch("play Yesterday by The Beatles")
        assertEquals("Yesterday", query.title)
        assertEquals("The Beatles", query.artist)
    }
}
