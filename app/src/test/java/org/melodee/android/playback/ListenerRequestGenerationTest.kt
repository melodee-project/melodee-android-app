package org.melodee.android.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenerRequestGenerationTest {
    @Test
    fun `an account change invalidates reads and local actions from the old account`() {
        val generations = ListenerRequestGeneration()
        val token = generations.snapshot()

        generations.accountChanged()

        assertFalse(generations.isAccountCurrent(token))
        assertFalse(generations.isCurrent(token))
    }

    @Test
    fun `a reload invalidates listener-state reads but not a same-account accepted toggle`() {
        val generations = ListenerRequestGeneration()
        val token = generations.snapshot()

        generations.libraryReloaded()

        assertTrue(generations.isAccountCurrent(token))
        assertFalse(generations.isCurrent(token))
    }

    @Test
    fun `clearing overrides removes both rendered favorite and dislike state`() {
        val state = LibraryUiState(
            trackFavoriteOverrides = mapOf("track-1" to true),
            trackDislikeOverrides = mapOf("track-2" to true),
        )

        val cleared = state.withClearedTrackOverrides()

        assertTrue(cleared.trackFavoriteOverrides.isEmpty())
        assertTrue(cleared.trackDislikeOverrides.isEmpty())
    }
}
