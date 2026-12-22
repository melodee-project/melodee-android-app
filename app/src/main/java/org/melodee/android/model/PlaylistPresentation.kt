package org.melodee.android.model

/**
 * A dynamic playlist has no stored entry rows. The server evaluates its membership
 * on every read, so its browse `entryCount` is zero and must never be presented as a
 * song count.
 */
fun Playlist.isDynamicPlaylist(): Boolean = kind.equals("dynamic", ignoreCase = true)

/**
 * The Home "Your playlists" strip.
 *
 * Owned static/concert playlists come first, then public (shared) static/concert
 * playlists, then dynamic playlists as the documented fallback. A playlist is
 * never shown twice, and an empty result means the whole section is hidden.
 */
/** Only owned static/concert playlists accept a stored entry append. */
fun addablePlaylists(playlists: List<Playlist>): List<Playlist> =
    playlists.filter { it.owned && !it.isDynamicPlaylist() }

fun homePlaylists(playlists: List<Playlist>, limit: Int = 2): List<Playlist> {
    val distinct = playlists.distinctBy { it.id }
    fun ownedStatic() = distinct.filter { it.owned && !it.isDynamicPlaylist() }
    fun sharedStatic() = distinct.filter { !it.owned && !it.isDynamicPlaylist() }
    fun ownedDynamic() = distinct.filter { it.owned && it.isDynamicPlaylist() }
    fun sharedDynamic() = distinct.filter { !it.owned && it.isDynamicPlaylist() }
    return (ownedStatic() + sharedStatic() + ownedDynamic() + sharedDynamic()).take(limit)
}

/**
 * The one supporting label for a playlist across phone tiles, library rows and the
 * Android Auto browse tree.
 *
 * Dynamic playlists prefer a confirmed list-level match count, then a non-blank
 * server description where a description-based subtitle is useful (Home and Auto),
 * and otherwise "Dynamic playlist". A missing count means unknown: it must never
 * render as zero. A confirmed zero is the distinct "No matches" state.
 * Static playlists keep their honest stored entry count.
 *
 * Library rows pass [preferDescription] = false so the server description does not
 * displace the stable dynamic/static affordance in a compact list.
 */
fun playlistSubtitle(
    playlist: Playlist,
    preferDescription: Boolean = true,
): String {
    if (playlist.isDynamicPlaylist()) {
        playlist.resultCount?.let { return playlistCountLabel(it, playlist.hasMoreMatches) }
        val description = playlist.description?.trim().orEmpty()
        return if (preferDescription && description.isNotEmpty()) description else "Dynamic playlist"
    }
    return when (playlist.entryCount) {
        1 -> "1 song"
        else -> "${playlist.entryCount} songs"
    }
}

/**
 * Bounded count label for a dynamic playlist. A zero result is a real empty
 * result, not an absent count; `N+` means matches exceeded the server's cap.
 */
fun playlistCountLabel(count: Int, hasMoreMatches: Boolean = false): String {
    if (count == 0 && !hasMoreMatches) return "No matches"
    val number = if (hasMoreMatches) "$count+" else count.toString()
    return if (count == 1 && !hasMoreMatches) "$number song" else "$number songs"
}
