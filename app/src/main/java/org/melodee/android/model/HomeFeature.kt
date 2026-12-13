package org.melodee.android.model

import kotlin.random.Random

/**
 * Pick the release for Home's "From Your Library" card.
 *
 * A favorite release wins and is chosen uniformly. Otherwise the release with the
 * most distinct favorited-or-rated tracks wins, with a random tie-break. Null means
 * the account has neither favorite releases nor favorite/rated tracks, so the caller
 * may keep the existing recent/first album fallback.
 */
fun chooseHomeFeatureRelease(index: ListenerIndex, random: Random = Random.Default): String? {
    if (index.favoriteReleases.isNotEmpty()) {
        return index.favoriteReleases.sorted().random(random)
    }
    val counts = index.releaseActivityCounts()
    val maximum = counts.values.maxOrNull() ?: return null
    return counts.filterValues { it == maximum }.keys.sorted().random(random)
}
