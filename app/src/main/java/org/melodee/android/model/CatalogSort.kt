package org.melodee.android.model

/**
 * Album-list ordering offered by the native catalog API (contract 1.15.0+).
 *
 * [apiSort] is null for the historical server order, so the client does not send
 * a sort parameter it cannot honestly label. The server binds its opaque cursor to
 * this sort and direction, so changing [AlbumSort] always starts a new cursor chain.
 */
enum class AlbumSort(
    val label: String,
    val apiSort: String?,
    val apiDirection: String?,
) {
    LIBRARY_ORDER("Library order", null, null),
    TITLE_AZ("Title A–Z", "release", "asc"),
    ARTIST_AZ("Artist A–Z", "mainArtist", "asc"),
    NEWEST_YEAR("Newest year", "originalYear", "desc"),
    RECENTLY_ADDED("Recently added", "created", "desc"),
}

/** Artist-list ordering offered by the native catalog API (contract 1.15.0+). */
enum class ArtistSort(
    val label: String,
    val apiSort: String?,
    val apiDirection: String?,
) {
    LIBRARY_ORDER("Library order", null, null),
    NAME_AZ("Name A–Z", "artist", "asc"),
    RECENTLY_ADDED("Recently added", "created", "desc"),
}
