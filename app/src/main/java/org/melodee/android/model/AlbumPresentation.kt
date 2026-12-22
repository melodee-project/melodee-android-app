package org.melodee.android.model

/**
 * The server's complete runtime for a Release, or null when it did not publish one.
 *
 * [Album.runtimeKnownTrackCount] tells how many tracks contributed. When it is lower
 * than the release's track count the value is a lower bound, so the label carries a
 * trailing `+` instead of claiming an exact total.
 */
fun albumRuntimeLabel(album: Album): String? =
    albumRuntimeLabel(album.runtimeMs, album.runtimeKnownTrackCount, album.trackCount)

internal fun albumRuntimeLabel(
    runtimeMs: Long?,
    runtimeKnownTrackCount: Int,
    trackCount: Int,
): String? {
    val duration = runtimeMs?.takeIf { it > 0 } ?: return null
    val totalMinutes = (duration / 60_000).coerceAtLeast(1)
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    val label = when {
        hours > 0 && minutes > 0 -> "$hours hr $minutes min"
        hours > 0 -> "$hours hr"
        else -> "$minutes min"
    }
    val partial = trackCount > 0 && runtimeKnownTrackCount < trackCount
    return if (partial) "$label+" else label
}
