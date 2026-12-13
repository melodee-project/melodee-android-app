package org.melodee.android.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryNavigationTest {
    @Test
    fun `library detail routes keep the library tab selected`() {
        assertTrue(isLibraryContext("library"))
        assertTrue(isLibraryContext("album/album-1"))
        assertTrue(isLibraryContext("playlist/playlist-1"))
        assertTrue(isLibraryContext("artist/artist-1"))
    }

    @Test
    fun `unrelated destinations do not select the library tab`() {
        assertFalse(isLibraryContext("home"))
        assertFalse(isLibraryContext("search"))
        assertFalse(isLibraryContext("settings"))
        assertFalse(isLibraryContext("player"))
    }

    @Test
    fun `the visible destination selects exactly one top-level tab`() {
        assertTrue(isTopLevelTabSelected("home", "home"))
        assertTrue(isTopLevelTabSelected("settings", "settings"))
        assertFalse(isTopLevelTabSelected("settings", "home"))
        assertFalse(isTopLevelTabSelected("home", "settings"))
        assertTrue(isTopLevelTabSelected("library", "album/album-1"))
        assertFalse(isTopLevelTabSelected("home", "album/album-1"))
        assertFalse(isTopLevelTabSelected("library", "player"))
    }
}
