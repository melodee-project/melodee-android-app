package org.melodee.android.model

/**
 * A dynamic playlist has no stored entry rows. The server evaluates its membership
 * on every read, so its browse `entryCount` is zero and must never be presented as a
 * song count.
 */
fun Playlist.isDynamicPlaylist(): Boolean = kind.equals("dynamic", ignoreCase = true)

/**
 * The one supporting label for a playlist across phone tiles, library rows and the
 * Android Auto browse tree.
 *
 * Dynamic playlists prefer a non-blank server description where a description-based
 * subtitle is useful (Home and Auto) and otherwise fall back to "Dynamic playlist",
 * never to a `0 songs` label. Static playlists keep their honest loaded entry count.
 *
 * Library rows pass [preferDescription] = false so the server description does not
 * displace the stable dynamic/static affordance in a compact list.
 */
fun playlistSubtitle(playlist: Playlist, preferDescription: Boolean = true): String {
    if (playlist.isDynamicPlaylist()) {
        val description = playlist.description?.trim().orEmpty()
        return if (preferDescription && description.isNotEmpty()) description else "Dynamic playlist"
    }
    return when (playlist.entryCount) {
        1 -> "1 song"
        else -> "${playlist.entryCount} songs"
    }
}
