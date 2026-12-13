package org.melodee.android.model

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFeatureTest {
    @Test
    fun `a favorite release is chosen when one exists`() {
        val index = ListenerIndex(
            favoriteReleases = setOf("release-b", "release-a"),
            favoriteTracks = setOf("track-1"),
            trackReleaseIds = mapOf("track-1" to "release-c"),
        )
        assertEquals("release-a", chooseHomeFeatureRelease(index, Random(1)))
    }

    @Test
    fun `the release with the most favorite or rated tracks wins`() {
        val index = ListenerIndex(
            favoriteTracks = setOf("t1", "t2"),
            trackRatings = mapOf("t3" to 5, "t4" to 4),
            trackReleaseIds = mapOf(
                "t1" to "release-a",
                "t2" to "release-a",
                "t3" to "release-a",
                "t4" to "release-b",
            ),
        )
        assertEquals("release-a", chooseHomeFeatureRelease(index, Random(2)))
    }

    @Test
    fun `ties are broken deterministically with the supplied random`() {
        val index = ListenerIndex(
            favoriteTracks = setOf("t1", "t2"),
            trackReleaseIds = mapOf("t1" to "release-a", "t2" to "release-b"),
        )
        // Both have one active track; the same seed must always pick the same release.
        val first = chooseHomeFeatureRelease(index, Random(3))
        val second = chooseHomeFeatureRelease(index, Random(3))
        assertEquals(first, second)
        assertTrue(first == "release-a" || first == "release-b")
    }

    @Test
    fun `no favorites or ratings leaves the caller's fallback in charge`() {
        assertNull(chooseHomeFeatureRelease(ListenerIndex(), Random(4)))
    }
}
