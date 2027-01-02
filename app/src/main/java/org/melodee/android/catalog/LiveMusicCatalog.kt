package org.melodee.android.catalog

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.melodee.android.BuildConfig
import org.melodee.android.R
import org.melodee.android.live.api.ApiException
import org.melodee.android.live.api.ApiProtocolException
import org.melodee.android.live.api.ArtistDto
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.api.PlaylistDto
import org.melodee.android.live.api.ReleaseDto
import org.melodee.android.live.api.ServerOrigin
import org.melodee.android.live.api.TrackDto
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.android.live.auth.NotSignedInException
import org.melodee.android.live.catalog.ARTWORK_OWNER_ARTIST
import org.melodee.android.live.catalog.ARTWORK_OWNER_PLAYLIST
import org.melodee.android.live.catalog.ARTWORK_OWNER_RELEASE
import org.melodee.android.live.catalog.ARTWORK_OWNER_TRACK
import org.melodee.android.live.catalog.mapPage
import org.melodee.android.live.catalog.ownerArtwork
import org.melodee.android.live.catalog.streamIdentity
import org.melodee.android.live.catalog.toAlbum
import org.melodee.android.live.catalog.toEntries
import org.melodee.android.live.catalog.toArtist
import org.melodee.android.live.catalog.toArtistRelationship
import org.melodee.android.live.catalog.toCatalogStats
import org.melodee.android.live.catalog.toListenerIndex
import org.melodee.android.live.catalog.toListeningStats
import org.melodee.android.live.catalog.toPlaylist
import org.melodee.android.live.catalog.toUserStateSummary
import org.melodee.android.live.catalog.toTrack
import org.melodee.android.live.catalog.toTracks
import org.melodee.android.model.Album
import org.melodee.android.model.Artwork
import org.melodee.android.model.Artist
import org.melodee.android.model.ArtistRelationship
import org.melodee.android.model.HomeFeed
import org.melodee.android.model.ListenerIndex
import org.melodee.android.model.Page
import org.melodee.android.model.Playlist
import org.melodee.android.model.SearchCounts
import org.melodee.android.model.SearchResults
import org.melodee.android.model.StatsSnapshot
import org.melodee.android.model.Track
import org.melodee.android.model.ListenerState
import org.melodee.android.model.isDynamicPlaylist
import org.melodee.android.model.playlistSubtitle
import org.melodee.core.auth.AccountScope

/**
 * Small access-ordered LRU map for browse metadata.
 *
 * Reads refresh recency, so every access must be made under
 * `synchronized(this)` in [LiveMusicCatalog].
 */
internal class BoundedLruMap<K, V>(val maxEntries: Int) : LinkedHashMap<K, V>(
    (maxEntries / 0.75f).toInt() + 1,
    0.75f,
    true,
) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
        size > maxEntries
}

internal object CatalogCacheLimits {
    const val TRACKS = 2_000
    const val ALBUMS = 500
    const val ARTISTS = 500
    const val PLAYLISTS = 500
    const val ALBUM_TRACKS = 100
    const val PLAYLIST_TRACKS = 100
    const val NODE_CHAINS = 64
    const val SEARCH_CHAINS = 64
}

/**
 * Authenticated native-v1 catalog.
 *
 * Pagination is server-cursor based end to end. Android Auto's page-number
 * expectations are bridged by remembering one cursor chain per browsable node, so
 * answering a page request never fetches the whole library and never re-fetches
 * pages the host already asked for.
 *
 * All state is scoped to the current server/account and cleared when that changes.
 */
class LiveMusicCatalog(
    private val api: MelodeeApi,
    private val session: LiveSessionManager,
    private val allowInsecureLoopback: Boolean,
) : MusicCatalog {
    private val lock = Mutex()
    private val userStateLock = Mutex()
    private var cachedUserState: org.melodee.android.live.api.UserStateExportDto? = null
    private var cachedUserStateAtMillis = 0L
    private var scopeKey: String? = null
    private var origin: ServerOrigin? = null
    private var account: AccountScope? = null

    private val tracksById = BoundedLruMap<String, Track>(CatalogCacheLimits.TRACKS)
    private val albumsById = BoundedLruMap<String, Album>(CatalogCacheLimits.ALBUMS)
    private val artistsById = BoundedLruMap<String, Artist>(CatalogCacheLimits.ARTISTS)
    private val playlistsById = BoundedLruMap<String, Playlist>(CatalogCacheLimits.PLAYLISTS)
    private val albumTracks = BoundedLruMap<String, List<Track>>(CatalogCacheLimits.ALBUM_TRACKS)
    private val playlistTracks = BoundedLruMap<String, List<Track>>(CatalogCacheLimits.PLAYLIST_TRACKS)

    private val nodeChains = BoundedLruMap<String, CursorChain>(CatalogCacheLimits.NODE_CHAINS)
    private val searchChains = BoundedLruMap<String, SearchChain>(CatalogCacheLimits.SEARCH_CHAINS)

    private val homeArtwork = resourceArtwork(R.drawable.ic_auto_home)
    private val libraryArtwork = resourceArtwork(R.drawable.ic_auto_library)
    private val albumsArtwork = resourceArtwork(R.drawable.ic_auto_albums)
    private val artistsArtwork = resourceArtwork(R.drawable.ic_auto_artists)
    private val songsArtwork = resourceArtwork(R.drawable.ic_auto_songs)
    private val playlistsArtwork = resourceArtwork(R.drawable.ic_auto_playlists)
    private val favoritesArtwork = resourceArtwork(R.drawable.ic_auto_favorites)

    private data class Ctx(val account: AccountScope, val origin: ServerOrigin)

    private inner class CursorChain {
        val mutex = Mutex()
        var pageSize = 0
        val pages = HashMap<Int, List<MediaItem>>()
        val pending = ArrayDeque<MediaItem>()
        val seenCursors = HashSet<String>()
        var nextCursor: String? = null
        var exhausted = false
    }

    private inner class SearchChain {
        val mutex = Mutex()
        var pageSize = 0
        val pages = HashMap<Int, List<MediaItem>>()
        val pending = ArrayDeque<MediaItem>()
        val seenTrackCursors = HashSet<String>()
        val seenAlbumCursors = HashSet<String>()
        val seenArtistCursors = HashSet<String>()
        var initialLoaded = false
        var trackCursor: String? = null
        var albumCursor: String? = null
        var artistCursor: String? = null
    }

    override fun trackFromMediaItem(item: MediaItem): Track? = LiveMediaItems.trackFrom(item)

    override fun clearCaches() {
        synchronized(this) {
            scopeKey = null
            origin = null
            account = null
            clearCachesLocked()
        }
    }

    private suspend fun context(): Ctx = lock.withLock {
        val live = session.currentAccount() ?: throw NotSignedInException()
        val key = "${live.serverId}|${live.accountId}"
        val serverOrigin = OriginPolicy.normalize(live.serverId, allowInsecureLoopback).getOrElse {
            throw NotSignedInException()
        }
        synchronized(this) {
            if (scopeKey != key) {
                clearCachesLocked()
                scopeKey = key
            }
            account = AccountScope(live.serverId, live.accountId)
            origin = serverOrigin
            Ctx(AccountScope(live.serverId, live.accountId), serverOrigin)
        }
    }

    /** Caller must hold `synchronized(this)`. */
    private fun clearCachesLocked() {
        tracksById.clear()
        albumsById.clear()
        artistsById.clear()
        playlistsById.clear()
        albumTracks.clear()
        playlistTracks.clear()
        nodeChains.clear()
        searchChains.clear()
        cachedUserState = null
        cachedUserStateAtMillis = 0L
    }

    private fun currentScope(): AccountScope? = synchronized(this) { account }

    private fun currentOrigin(): ServerOrigin? = synchronized(this) { origin }

    /**
     * A read whose limit must fit the server's configuration.
     *
     * If a deployment lowers its maximum after the client learned it, only a paged
     * read is retried, once, after refreshing capabilities. Mutations and play
     * reports never use this helper, and an invalid limit never means sign-out.
     */
    private suspend fun <T> pagedRead(
        ctx: Ctx,
        requested: Int,
        block: suspend (ServerOrigin, String, Int) -> T,
    ): T {
        val target = requested.coerceIn(1, MusicCatalog.MAX_LIMIT)
        val firstLimit = session.pageLimits(ctx.account).limit(target, MusicCatalog.MAX_LIMIT)
        return try {
            session.authorized { origin, token -> block(origin, token, firstLimit) }
        } catch (error: ApiException) {
            if (error.code != "invalid_limit") throw error
            val accountBefore = session.currentAccount()
            if (session.refreshServerPolicy().isFailure) throw error
            if (session.currentAccount() != accountBefore) throw error
            val retryLimit = session.pageLimits(ctx.account).limit(target, MusicCatalog.MAX_LIMIT)
            if (retryLimit == firstLimit) throw error
            session.authorized { origin, token -> block(origin, token, retryLimit) }
        }
    }

    // -- Media3 browse/play tree -------------------------------------------

    override suspend fun root(): MediaItem = node(ROOT, "Melodee")

    override suspend fun item(mediaId: String): MediaItem? {
        // Media identities embed the server/account, so the scope must be resolved
        // before any playable item is built.
        val ctx = context()
        when (mediaId) {
            ROOT -> return node(ROOT, "Melodee")
            HOME -> return node(HOME, "Home", artwork = homeArtwork)
            LIBRARY -> return node(LIBRARY, "Library", artwork = libraryArtwork)
            ALBUMS -> return node(ALBUMS, "Albums", artwork = albumsArtwork)
            ARTISTS -> return node(ARTISTS, "Artists", artwork = artistsArtwork)
            SONGS -> return node(SONGS, "Songs", artwork = songsArtwork)
            PLAYLISTS -> return node(PLAYLISTS, "Playlists", artwork = playlistsArtwork)
            FAVORITES -> return node(FAVORITES, "Favorites", artwork = favoritesArtwork)
        }
        if (mediaId.startsWith(TRACK_PREFIX)) {
            val id = mediaId.removePrefix(TRACK_PREFIX)
            val track = knownTrack(id) ?: return null
            return mediaItem(track, ctx)
        }
        if (mediaId.startsWith(ALBUM_PREFIX)) {
            val id = mediaId.removePrefix(ALBUM_PREFIX)
            return albumNode(album(id) ?: return null)
        }
        if (mediaId.startsWith(ARTIST_PREFIX)) {
            val id = mediaId.removePrefix(ARTIST_PREFIX)
            return artistNode(artist(id) ?: return null)
        }
        if (mediaId.startsWith(PLAYLIST_PREFIX)) {
            val id = mediaId.removePrefix(PLAYLIST_PREFIX)
            return playlistNode(playlist(id) ?: return null)
        }
        return null
    }

    override suspend fun children(mediaId: String, page: Int, pageSize: Int): List<MediaItem> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, MusicCatalog.MAX_LIMIT)
        return when {
            mediaId == ROOT -> listOf(
                node(HOME, "Home", artwork = homeArtwork),
                node(LIBRARY, "Library", artwork = libraryArtwork),
                node(PLAYLISTS, "Playlists", artwork = playlistsArtwork),
                node(FAVORITES, "Favorites", artwork = favoritesArtwork),
            )

            mediaId == HOME -> {
                val feed = home()
                feed.recentAlbums.take(6).map(::albumNode) +
                    feed.playlists.take(4).map(::playlistNode) +
                    feed.recentTracks.take(8).map(::mediaItemFor)
            }

            mediaId == LIBRARY -> listOf(
                node(ALBUMS, "Albums", artwork = albumsArtwork),
                node(ARTISTS, "Artists", artwork = artistsArtwork),
                node(SONGS, "Songs", artwork = songsArtwork),
                node(FAVORITES, "Favorites", artwork = favoritesArtwork),
            )

            mediaId == ALBUMS -> cursorPage(mediaId, safePage, safeSize) { cursor, limit ->
                albums(cursor, limit).let { pageResult ->
                    pageResult.items.map(::albumNode) to pageResult.nextCursor
                }
            }

            mediaId == ARTISTS -> cursorPage(mediaId, safePage, safeSize) { cursor, limit ->
                artists(cursor, limit).let { pageResult ->
                    pageResult.items.map(::artistNode) to pageResult.nextCursor
                }
            }

            mediaId == SONGS -> cursorPage(mediaId, safePage, safeSize) { cursor, limit ->
                tracks(cursor, limit).let { pageResult ->
                    pageResult.items.map(::mediaItemFor) to pageResult.nextCursor
                }
            }

            mediaId == PLAYLISTS -> cursorPage(mediaId, safePage, safeSize) { cursor, limit ->
                playlists(cursor, limit).let { pageResult ->
                    pageResult.items.map(::playlistNode) to pageResult.nextCursor
                }
            }

            mediaId == FAVORITES -> cursorPage(mediaId, safePage, safeSize) { cursor, limit ->
                favorites(cursor, limit).let { pageResult ->
                    pageResult.items.map(::mediaItemFor) to pageResult.nextCursor
                }
            }

            mediaId.startsWith(ALBUM_PREFIX) -> {
                val items = albumTracks(mediaId.removePrefix(ALBUM_PREFIX)).map(::mediaItemFor)
                slice(items, safePage, safeSize)
            }

            mediaId.startsWith(PLAYLIST_PREFIX) -> {
                val items = playlistTracks(mediaId.removePrefix(PLAYLIST_PREFIX)).map(::mediaItemFor)
                slice(items, safePage, safeSize)
            }

            mediaId.startsWith(ARTIST_PREFIX) -> cursorPage(mediaId, safePage, safeSize) { cursor, limit ->
                artistReleases(mediaId.removePrefix(ARTIST_PREFIX), cursor, limit).let { pageResult ->
                    pageResult.items.map(::albumNode) to pageResult.nextCursor
                }
            }

            else -> emptyList()
        }
    }

    /**
     * Bridges a page number onto a server cursor chain.
     *
     * A server page is not a logical page once the deployment configures a smaller
     * page limit. The chain therefore consumes as many server pages as necessary and
     * retains the unconsumed tail in memory, so a numeric page request is still
     * filled exactly. The continuation stays local: the server only ever receives
     * the server's own cursor.
     */
    private suspend fun cursorPage(
        nodeId: String,
        page: Int,
        pageSize: Int,
        load: suspend (cursor: String?, limit: Int) -> Pair<List<MediaItem>, String?>,
    ): List<MediaItem> {
        // Resolve the account first. It may clear caches on an account/server
        // change, and that must happen before this chain enters the cache.
        context()
        val chain = synchronized(this) { nodeChains.getOrPut(nodeId) { CursorChain() } }
        return chain.mutex.withLock {
            synchronized(this) {
                if (chain.pageSize != 0 && chain.pageSize != pageSize) {
                    chain.pages.clear()
                    chain.pending.clear()
                    chain.seenCursors.clear()
                    chain.nextCursor = null
                    chain.exhausted = false
                }
                chain.pageSize = pageSize
                chain.pages[page]?.let { return@withLock it }
            }

            var fetched = 0
            val budget = pageBudget(page, pageSize)
            while (true) {
                val index = synchronized(this) {
                    chain.pages[page]?.let { return@withLock it }
                    var next = 1
                    while (chain.pages.containsKey(next)) next++
                    next
                }
                if (index > page) {
                    return@withLock synchronized(this) { chain.pages[page] }.orEmpty()
                }
                while (true) {
                    val enough = synchronized(this) {
                        chain.pending.size >= pageSize || chain.exhausted
                    }
                    if (enough) break
                    if (fetched >= budget) {
                        throw ApiProtocolException("server pagination needs too many requests for one page")
                    }
                    val cursor = synchronized(this) { chain.nextCursor }
                    val (items, next) = load(cursor, pageSize)
                    fetched++
                    synchronized(this) {
                        val nextValue = next?.takeIf { it.isNotBlank() }
                        val progressed = nextValue != null &&
                            nextValue != cursor && chain.seenCursors.add(nextValue)
                        if (progressed) {
                            chain.pending.addAll(items)
                            chain.nextCursor = nextValue
                        } else if (nextValue != null) {
                            // A cursor that did not advance makes no new progress.
                            // Do not append its items: a broken server can replay the
                            // same page and would otherwise duplicate list entries.
                            chain.exhausted = true
                        } else {
                            chain.pending.addAll(items)
                            chain.exhausted = true
                        }
                    }
                }
                val result = synchronized(this) {
                    val take = minOf(chain.pending.size, pageSize)
                    val pageItems = ArrayList<MediaItem>(take)
                    repeat(take) { pageItems += chain.pending.removeFirst() }
                    chain.pages[index] = pageItems
                    pageItems
                }
                if (index == page) return@withLock result
            }
            @Suppress("UNREACHABLE_CODE")
            return@withLock emptyList()
        }
    }

    /**
     * A page may need more requests when the server limit is one item, but a
     * hostile or broken cursor chain must not create an unbounded request loop.
     * The cap is a failure threshold, never a reason to return a short page.
     */
    private fun pageBudget(page: Int, pageSize: Int): Int =
        (page.toLong() * pageSize.toLong())
            .coerceIn(MIN_PAGE_FETCHES_PER_REQUEST.toLong(), MAX_PAGE_FETCHES_PER_REQUEST.toLong())
            .toInt()

    private fun slice(items: List<MediaItem>, page: Int, pageSize: Int): List<MediaItem> {
        val from = (page - 1) * pageSize
        if (from >= items.size) return emptyList()
        return items.subList(from, minOf(items.size, from + pageSize))
    }

    override suspend fun search(query: String, page: Int, pageSize: Int): List<MediaItem> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, MusicCatalog.MAX_LIMIT)
        val key = query.trim()
        if (key.isEmpty()) return emptyList()
        // Resolve the account before creating/using the chain so an account clear
        // cannot remove a chain that the current request is already using.
        context()
        val chain = synchronized(this) { searchChains.getOrPut(key) { SearchChain() } }
        return chain.mutex.withLock {
            synchronized(this) {
                if (safePage <= 1 || (chain.pageSize != 0 && chain.pageSize != safeSize)) {
                    chain.pages.clear()
                    chain.pending.clear()
                    chain.initialLoaded = false
                    chain.trackCursor = null
                    chain.albumCursor = null
                    chain.artistCursor = null
                    chain.seenTrackCursors.clear()
                    chain.seenAlbumCursors.clear()
                    chain.seenArtistCursors.clear()
                }
                chain.pageSize = safeSize
                chain.pages[safePage]?.let { return@withLock it }
            }

            var fetched = 0
            val budget = (pageBudget(safePage, safeSize).toLong() * 3L)
                .coerceAtMost(MAX_SEARCH_PAGE_FETCHES_PER_REQUEST.toLong())
                .toInt()
            while (true) {
                val index = synchronized(this) {
                    chain.pages[safePage]?.let { return@withLock it }
                    var next = 1
                    while (chain.pages.containsKey(next)) next++
                    next
                }
                if (index > safePage) {
                    return@withLock synchronized(this) { chain.pages[safePage] }.orEmpty()
                }
                while (true) {
                    val ready = synchronized(this) {
                        chain.pending.size >= safeSize || searchSourceExhausted(chain)
                    }
                    if (ready) break
                    if (fetched >= budget) {
                        throw ApiProtocolException("search pagination needs too many requests for one page")
                    }
                    val initial = synchronized(this) { !chain.initialLoaded }
                    if (initial) {
                        val results = searchDomain(key, "all", safeSize, null)
                        fetched++
                        synchronized(this) {
                            chain.pending.addAll(results.toMediaItems())
                            chain.trackCursor = searchCursor(
                                results.nextTrackCursor,
                                chain.seenTrackCursors,
                            )
                            chain.albumCursor = searchCursor(
                                results.nextAlbumCursor,
                                chain.seenAlbumCursors,
                            )
                            chain.artistCursor = searchCursor(
                                results.nextArtistCursor,
                                chain.seenArtistCursors,
                            )
                            chain.initialLoaded = true
                        }
                    } else {
                        // Fetch one continuation page per non-exhausted type before
                        // committing any of them. A failed round is retried from its
                        // original cursors instead of advancing later types first and
                        // changing the search order.
                        val roundItems = ArrayList<MediaItem>()
                        val trackCursor = synchronized(this) { chain.trackCursor }
                        val albumCursor = synchronized(this) { chain.albumCursor }
                        val artistCursor = synchronized(this) { chain.artistCursor }
                        var nextTrackCursor: String? = null
                        var nextAlbumCursor: String? = null
                        var nextArtistCursor: String? = null
                        var requestedType = false
                        if (trackCursor != null) {
                            val next = searchDomain(key, "tracks", safeSize, trackCursor)
                            fetched++
                            requestedType = true
                            val candidate = next.nextTrackCursor
                            // Replaying a consumed cursor can repeat rows; discard
                            // that response rather than append duplicates.
                            val repeated = !candidate.isNullOrBlank() &&
                                candidate in chain.seenTrackCursors
                            if (!repeated) roundItems += next.tracks.map(::mediaItemFor)
                            nextTrackCursor = unseenSearchCursor(
                                candidate,
                                chain.seenTrackCursors,
                            )
                        }
                        if (albumCursor != null) {
                            val next = searchDomain(key, "releases", safeSize, albumCursor)
                            fetched++
                            requestedType = true
                            val candidate = next.nextAlbumCursor
                            val repeated = !candidate.isNullOrBlank() &&
                                candidate in chain.seenAlbumCursors
                            if (!repeated) roundItems += next.albums.map(::albumNode)
                            nextAlbumCursor = unseenSearchCursor(
                                candidate,
                                chain.seenAlbumCursors,
                            )
                        }
                        if (artistCursor != null) {
                            val next = searchDomain(key, "artists", safeSize, artistCursor)
                            fetched++
                            requestedType = true
                            val candidate = next.nextArtistCursor
                            val repeated = !candidate.isNullOrBlank() &&
                                candidate in chain.seenArtistCursors
                            if (!repeated) roundItems += next.artists.map(::artistNode)
                            nextArtistCursor = unseenSearchCursor(
                                candidate,
                                chain.seenArtistCursors,
                            )
                        }
                        synchronized(this) {
                            chain.pending.addAll(roundItems)
                            if (trackCursor != null) {
                                chain.trackCursor = searchCursor(
                                    nextTrackCursor,
                                    chain.seenTrackCursors,
                                )
                            }
                            if (albumCursor != null) {
                                chain.albumCursor = searchCursor(
                                    nextAlbumCursor,
                                    chain.seenAlbumCursors,
                                )
                            }
                            if (artistCursor != null) {
                                chain.artistCursor = searchCursor(
                                    nextArtistCursor,
                                    chain.seenArtistCursors,
                                )
                            }
                            if (!requestedType) {
                                chain.trackCursor = null
                                chain.albumCursor = null
                                chain.artistCursor = null
                            }
                        }
                    }
                }
                val result = synchronized(this) {
                    val take = minOf(chain.pending.size, safeSize)
                    val pageItems = ArrayList<MediaItem>(take)
                    repeat(take) { pageItems += chain.pending.removeFirst() }
                    chain.pages[index] = pageItems
                    pageItems
                }
                if (index == safePage) return@withLock result
            }
            @Suppress("UNREACHABLE_CODE")
            return@withLock emptyList()
        }
    }

    private fun searchCursor(candidate: String?, seen: MutableSet<String>): String? {
        if (candidate.isNullOrBlank() || !seen.add(candidate)) return null
        return candidate
    }

    private fun unseenSearchCursor(candidate: String?, seen: Set<String>): String? =
        candidate?.takeIf { it.isNotBlank() && it !in seen }

    private fun searchSourceExhausted(chain: SearchChain): Boolean =
        chain.initialLoaded &&
            chain.trackCursor == null && chain.albumCursor == null && chain.artistCursor == null

    override suspend fun searchCount(query: String): Int =
        search(query, 1, MusicCatalog.DEFAULT_LIMIT).size

    private fun SearchResults.toMediaItems(): List<MediaItem> =
        tracks.map(::mediaItemFor) + albums.map(::albumNode) + artists.map(::artistNode)

    override suspend fun mediaItems(trackIds: List<String>): List<MediaItem> {
        if (trackIds.isEmpty()) return emptyList()
        val ctx = context()
        val result = ArrayList<MediaItem>(trackIds.size)
        for (id in trackIds) {
            val known = knownTrack(id)
            if (known != null) {
                result += mediaItem(known, ctx)
                continue
            }
            val resolved = runCatching { fetchTrackDetail(id) }.getOrNull() ?: continue
            result += mediaItem(resolved, ctx)
        }
        return result
    }

    override suspend fun mediaItemsFor(tracks: List<Track>): List<MediaItem> {
        if (tracks.isEmpty()) return emptyList()
        val ctx = context()
        return tracks.map { mediaItem(it, ctx) }
    }

    override suspend fun expandSelectionFor(item: MediaItem): List<String>? {
        val albumId = trackFromMediaItem(item)?.albumId?.takeIf { it.isNotBlank() }
        return if (albumId != null) {
            expandSelection(ALBUM_PREFIX + albumId)
        } else {
            expandSelection(item.mediaId)
        }
    }

    override suspend fun expandSelection(mediaId: String): List<String>? = when {
        mediaId.startsWith(TRACK_PREFIX) -> {
            val id = mediaId.removePrefix(TRACK_PREFIX)
            val detail = knownTrack(id) ?: runCatching { fetchTrackDetail(id) }.getOrNull()
            val releaseId = detail?.albumId?.takeIf { it.isNotBlank() }
            releaseId?.let { albumTracks(it).map(Track::id) }
        }

        mediaId.startsWith(ALBUM_PREFIX) ->
            albumTracks(mediaId.removePrefix(ALBUM_PREFIX)).map(Track::id)

        mediaId.startsWith(PLAYLIST_PREFIX) ->
            playlistTracks(mediaId.removePrefix(PLAYLIST_PREFIX)).map(Track::id)

        mediaId == FAVORITES -> favorites(null, MusicCatalog.MAX_LIMIT).items.map(Track::id)

        // An artist has no single ordered track list in the native API. Playback
        // expands from a chosen release instead of silently fetching every release.
        mediaId.startsWith(ARTIST_PREFIX) -> null

        else -> null
    }

    // -- Phone catalog -----------------------------------------------------

    override suspend fun home(): HomeFeed {
        val ctx = context()
        val albums = runCatching { albums(null, 8) }.getOrDefault(Page.empty()).items
        val playlists = runCatching { playlists(null, 8) }.getOrDefault(Page.empty()).items
        val recent = runCatching {
            pagedRead(ctx, 8) { origin, token, limit -> api.recent(origin, token, limit) }
        }.getOrNull()
        val recentTracks = recent?.items.orEmpty().map { item ->
            val known = knownTrack(item.trackId)
            val releaseId = item.releaseId?.takeIf { it.isNotBlank() } ?: known?.albumId.orEmpty()
            Track(
                id = item.trackId,
                title = item.title.ifBlank { known?.title ?: "Unknown song" },
                artist = item.artistName?.takeIf { it.isNotBlank() } ?: known?.artist.orEmpty(),
                artistId = item.artistId?.takeIf { it.isNotBlank() } ?: known?.artistId.orEmpty(),
                albumId = releaseId,
                albumTitle = item.releaseTitle?.takeIf { it.isNotBlank() }
                    ?: known?.albumTitle.orEmpty(),
                releaseYear = item.releaseYear ?: known?.releaseYear ?: 0,
                durationMs = known?.durationMs ?: 0,
                trackNumber = known?.trackNumber ?: 0,
                discNumber = known?.discNumber ?: 0,
                artwork = releaseId.takeIf { it.isNotBlank() }
                    ?.let { ownerArtwork(ctx.origin, ARTWORK_OWNER_RELEASE, it) }
                    ?: known?.artwork
                    ?: ownerArtwork(ctx.origin, ARTWORK_OWNER_TRACK, item.trackId)
                    ?: Artwork.Local(R.drawable.art_placeholder),
                assetId = known?.assetId.orEmpty(),
                assetDigest = known?.assetDigest.orEmpty(),
                assetFormat = known?.assetFormat.orEmpty(),
                editorialRevision = known?.editorialRevision ?: 0,
                favorite = known?.favorite ?: false,
                rating = known?.rating ?: 0,
                disliked = known?.disliked ?: false,
                pinned = known?.pinned ?: false,
            ).also { rememberTrack(it) }
        }
        return HomeFeed(albums, recentTracks, playlists)
    }

    override suspend fun albums(
        cursor: String?,
        limit: Int,
        sort: String?,
        direction: String?,
    ): Page<Album> {
        val ctx = context()
        val page = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.releases(
                origin,
                token,
                effectiveLimit,
                cursor,
                sort,
                direction,
            )
        }
        return page.mapPage { dto: ReleaseDto ->
            dto.toAlbum(ctx.origin).also { rememberAlbum(it) }
        }
    }

    override suspend fun album(id: String): Album? {
        // Browse summaries do not carry the caller's listener state; always load
        // the detail response before showing a collection.
        val ctx = context()
        val detail = session.authorized { _, token -> api.release(ctx.origin, token, id) }
        val album = detail.toAlbum(ctx.origin)
        rememberAlbum(album)
        val tracks = detail.toTracks(ctx.origin)
        tracks.forEach(::rememberTrack)
        synchronized(this) {
            albumTracks[id] = tracks
            albumsById[id] = album.copy(
                trackIds = tracks.map(Track::id),
                trackCount = album.trackCount.takeIf { it > 0 } ?: tracks.size,
            )
        }
        return synchronized(this) { albumsById[id] }
    }

    override suspend fun albumTracks(id: String): List<Track> {
        synchronized(this) { albumTracks[id] }?.let { return it }
        val ctx = context()
        val detail = session.authorized { _, token -> api.release(ctx.origin, token, id) }
        val album = detail.toAlbum(ctx.origin)
        rememberAlbum(album)
        val tracks = detail.toTracks(ctx.origin)
        tracks.forEach(::rememberTrack)
        synchronized(this) {
            albumTracks[id] = tracks
            albumsById[id] = album.copy(
                trackIds = tracks.map(Track::id),
                trackCount = album.trackCount.takeIf { it > 0 } ?: tracks.size,
            )
        }
        return tracks
    }

    override suspend fun artists(
        cursor: String?,
        limit: Int,
        sort: String?,
        direction: String?,
    ): Page<Artist> {
        val ctx = context()
        val page = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.artists(
                origin,
                token,
                effectiveLimit,
                cursor,
                sort,
                direction,
            )
        }
        return page.mapPage { dto: ArtistDto -> dto.toArtist(ctx.origin).also(::rememberArtist) }
    }

    override suspend fun artist(id: String): Artist? {
        // Browse summaries do not carry the caller's listener state.
        val ctx = context()
        val detail = pagedRead(ctx, MusicCatalog.DEFAULT_LIMIT) { origin, token, effectiveLimit ->
            api.artist(origin, token, id, effectiveLimit)
        }
        return detail.toArtist(ctx.origin).also(::rememberArtist)
    }

    override suspend fun artistReleases(id: String, cursor: String?, limit: Int): Page<Album> {
        val ctx = context()
        val detail = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.artist(origin, token, id, effectiveLimit, cursor)
        }
        rememberArtist(detail.toArtist(ctx.origin))
        return detail.releases.mapPage { dto: ReleaseDto -> dto.toAlbum(ctx.origin).also(::rememberAlbum) }
    }

    /**
     * Verified factual relationships for one artist.
     *
     * `GET /artists/{id}/relationships` was added after contract 1.5.0. A server that
     * predates it answers 404, which means "no relationship data", not a selection
     * failure, so the phone UI can keep rendering the artist normally.
     */
    override suspend fun artistRelationships(artistId: String): List<ArtistRelationship> {
        val ctx = context()
        val response = try {
            session.authorized { _, token -> api.artistRelationships(ctx.origin, token, artistId) }
        } catch (error: ApiException) {
            if (error.statusCode == 404) return emptyList()
            throw error
        }
        return response.items
            .map { it.toArtistRelationship() }
            .filter { it.relatedArtistId.isNotBlank() }
            .distinctBy(ArtistRelationship::id)
    }

    override suspend fun playlists(
        cursor: String?,
        limit: Int,
        includeDynamicCounts: Boolean,
    ): Page<Playlist> {
        val ctx = context()
        val page = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.playlists(
                origin,
                token,
                effectiveLimit,
                cursor,
                includeDynamicCounts,
            )
        }
        return page.mapPage { dto: PlaylistDto -> dto.toPlaylist(ctx.origin).also(::rememberPlaylist) }
    }

    override suspend fun playlist(id: String): Playlist? {
        knownPlaylist(id)?.let { return it }
        val ctx = context()
        val detail = pagedRead(ctx, MusicCatalog.MAX_LIMIT) { origin, token, effectiveLimit ->
            api.playlist(origin, token, id, effectiveLimit)
        }
        val playlist = detail.toPlaylist(ctx.origin)
        rememberPlaylist(playlist)
        return playlist
    }

    override suspend fun addPlaylistEntry(playlistId: String, revision: Long, trackId: String): Long {
        val ctx = context()
        val result = session.authorized { _, token ->
            api.addPlaylistEntry(ctx.origin, token, playlistId, revision, trackId)
        }
        synchronized(this) {
            playlistsById[playlistId]?.let {
                playlistsById[playlistId] = it.copy(
                    revision = result.revision,
                    entryCount = it.entryCount + 1,
                )
            }
        }
        return result.revision
    }

    override suspend fun createPlaylistWithTrack(title: String, trackId: String): String {
        val ctx = context()
        val request = org.melodee.android.live.api.PlaylistImportRequestDto(
            mode = "create",
            idempotencyKey = java.util.UUID.randomUUID().toString(),
            playlist = org.melodee.android.live.api.PlaylistCreateDto(
                title = title.trim(),
                kind = "static",
                visibility = "private",
            ),
            entries = listOf(org.melodee.android.live.api.PlaylistImportEntryDto(trackId = trackId)),
        )
        val result = session.authorized { _, token ->
            api.importPlaylist(ctx.origin, token, request)
        }
        return result.playlistId
    }

    /**
     * Static/concert playlists return their ordered entries in the detail response;
     * dynamic playlists are evaluated by the server with its own cursor. Entry order
     * and duplicate occurrences are preserved exactly.
     *
     * A dynamic playlist is deliberately never served from [playlistTracks] and never
     * pinned there: its membership (and order, for random-ordered playlists) is a new
     * server evaluation on every open. Static/concert playlists remain cached because
     * their stored entry rows cannot change without a new revision.
     */
    override suspend fun playlistTracks(id: String): List<Track> {
        val knownDynamic = knownPlaylist(id)?.isDynamicPlaylist() == true
        if (knownDynamic) {
            synchronized(this) { playlistTracks.remove(id) }
        } else {
            synchronized(this) { playlistTracks[id] }?.let { return it }
        }
        val ctx = context()
        val detail = pagedRead(ctx, MusicCatalog.MAX_LIMIT) { origin, token, effectiveLimit ->
            api.playlist(origin, token, id, effectiveLimit)
        }
        val playlist = detail.toPlaylist(ctx.origin)
        rememberPlaylist(playlist)
        val tracks: List<Track> = if (playlist.isDynamicPlaylist()) {
            val items = detail.evaluated?.items
                ?: error("The server did not evaluate this dynamic playlist.")
            items.map { dto ->
                dto.toTrack(ctx.origin, knownTrack(dto.id)).also(::rememberTrack)
            }
        } else {
            val entries = detail.toEntries().filter { it.available }
            val resolved = entries.mapNotNull { entry ->
                knownTrack(entry.trackId)?.copy(title = entry.title)
                    ?: Track(
                        id = entry.trackId,
                        title = entry.title.ifBlank { "Unknown song" },
                        artist = entry.artistName,
                        artistId = entry.artistId,
                        albumId = entry.releaseId,
                        albumTitle = entry.releaseTitle,
                        releaseYear = entry.releaseYear,
                        durationMs = 0,
                        trackNumber = entry.position,
                        artwork = entry.releaseId.takeIf { it.isNotBlank() }
                            ?.let { ownerArtwork(ctx.origin, ARTWORK_OWNER_RELEASE, it) }
                            ?: ownerArtwork(ctx.origin, ARTWORK_OWNER_TRACK, entry.trackId)
                            ?: Artwork.Local(R.drawable.art_placeholder),
                    ).also(::rememberTrack)
            }
            resolved
        }
        if (playlist.isDynamicPlaylist()) {
            synchronized(this) { playlistTracks.remove(id) }
        } else {
            synchronized(this) { playlistTracks[id] = tracks }
        }
        return tracks
    }

    /**
     * Dynamic playlists are evaluated with a bounded page; preserve whether the
     * server reported another evaluation cursor so the UI can say "N+", not "N".
     */
    override suspend fun playlistTracksPage(id: String, limit: Int): org.melodee.android.model.PlaylistTracksPage {
        val known = knownPlaylist(id)
        if (known?.isDynamicPlaylist() != true) {
            return org.melodee.android.model.PlaylistTracksPage(playlistTracks(id), false)
        }
        val ctx = context()
        val detail = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.playlist(origin, token, id, effectiveLimit)
        }
        val playlist = detail.toPlaylist(ctx.origin)
        rememberPlaylist(playlist)
        val evaluated = detail.evaluated
            ?: error("The server did not evaluate this dynamic playlist.")
        val tracks = evaluated.items.map { dto ->
            dto.toTrack(ctx.origin, knownTrack(dto.id)).also(::rememberTrack)
        }
        return org.melodee.android.model.PlaylistTracksPage(
            tracks = tracks,
            hasMore = evaluated.nextCursor != null,
        )
    }

    override suspend fun tracks(cursor: String?, limit: Int, query: String?): Page<Track> {
        val ctx = context()
        val page = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.tracks(
                origin,
                token,
                effectiveLimit,
                cursor,
                query = query,
                sort = "title",
                direction = "asc",
            )
        }
        return Page(
            page.items.map { dto: TrackDto ->
                dto.toTrack(ctx.origin, knownTrack(dto.id)).also(::rememberTrack)
            },
            page.nextCursor,
        )
    }

    /**
     * A bounded filtered Track lookup for voice resolution.
     *
     * The server applies the title/artist/release filters before the LIMIT, so a
     * large library does not have to be scanned by the client. When the deployment's
     * page maximum is below the lookup bound, follow the server's cursors until the
     * bound is filled or the source is exhausted. The cursor is internal; a voice
     * request is a bounded lookup, never an unbounded library walk.
     */
    override suspend fun searchTracks(
        title: String?,
        artist: String?,
        release: String?,
        limit: Int,
    ): List<Track> {
        val target = limit.coerceIn(1, MusicCatalog.MAX_LIMIT)
        val ctx = context()
        val tracks = ArrayList<Track>(target)
        val seenCursors = HashSet<String>()
        var cursor: String? = null
        var fetched = 0
        val budget = target.coerceAtLeast(MIN_LOOKUP_FETCHES) + 1
        while (tracks.size < target) {
            if (fetched >= budget) {
                throw ApiProtocolException("voice lookup needs too many server pages")
            }
            val currentCursor = cursor
            val page = pagedRead(ctx, target) { origin, token, effectiveLimit ->
                api.tracks(
                    origin,
                    token,
                    effectiveLimit,
                    cursor = currentCursor,
                    query = title,
                    artist = artist,
                    release = release,
                    sort = "title",
                    direction = "asc",
                )
            }
            fetched++
            tracks += page.items.map { dto: TrackDto ->
                dto.toTrack(ctx.origin, knownTrack(dto.id)).also(::rememberTrack)
            }
            val next = page.nextCursor?.takeUnless { it.isBlank() }
            if (next == null || next == currentCursor || !seenCursors.add(next)) break
            cursor = next
        }
        return tracks.take(target)
    }

    /**
     * A one-shot random selection from the server's eligible set.
     *
     * This is intentionally not paged or cached: a "shuffle mix" is a fresh read, and
     * the caller decides what to do when the server has no eligible tracks.
     */
    override suspend fun randomTracks(
        limit: Int,
        favoriteOnly: Boolean,
        minRating: Int,
        ratingSource: String,
        minCommunityRatingCount: Int,
        excludeDisliked: Boolean,
        excludeDislikedReleases: Boolean,
        excludeDislikedArtists: Boolean,
    ): List<Track> {
        val ctx = context()
        val page = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.randomTracks(
                origin,
                token,
                limit = effectiveLimit,
                favoriteOnly = favoriteOnly,
                minRating = minRating,
                ratingSource = ratingSource,
                minCommunityRatingCount = minCommunityRatingCount,
                excludeDisliked = excludeDisliked,
                excludeDislikedReleases = excludeDislikedReleases,
                excludeDislikedArtists = excludeDislikedArtists,
            )
        }
        return page.items.map { dto: TrackDto ->
            dto.toTrack(ctx.origin, knownTrack(dto.id)).also(::rememberTrack)
        }
    }

    override suspend fun shuffleMixPage(
        mix: org.melodee.android.model.ShuffleMix,
        seed: String,
        cursor: String?,
        limit: Int,
    ): Page<Track> {
        val ctx = context()
        val source = mix.source
        val favoriteOnly = source == org.melodee.android.model.ShuffleSource.FAVORITES
        val rated = source == org.melodee.android.model.ShuffleSource.MY_RATED ||
            source == org.melodee.android.model.ShuffleSource.COMMUNITY_RATED
        val community = source == org.melodee.android.model.ShuffleSource.COMMUNITY_RATED
        val page = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.randomTracks(
                origin,
                token,
                limit = effectiveLimit,
                favoriteOnly = favoriteOnly,
                minRating = if (rated) mix.minRating else 0,
                ratingSource = if (community) "community" else "mine",
                minCommunityRatingCount = 1,
                excludeDisliked = true,
                excludeDislikedReleases = true,
                excludeDislikedArtists = true,
                seed = seed,
                cursor = cursor,
            )
        }
        return Page(
            items = page.items.map { dto: TrackDto ->
                dto.toTrack(ctx.origin, knownTrack(dto.id)).also(::rememberTrack)
            },
            nextCursor = page.nextCursor,
        )
    }

    override suspend fun mqlTracks(query: String, limit: Int): List<Track> {
        val ctx = context()
        val result = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.mqlExecute(origin, token, query, effectiveLimit)
        }
        return result.items.map { dto ->
            dto.toTrack(ctx.origin, knownTrack(dto.id)).also(::rememberTrack)
        }
    }

    override suspend fun favorites(cursor: String?, limit: Int): Page<Track> {
        val ctx = context()
        val page = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.favorites(origin, token, effectiveLimit, cursor)
        }
        return Page(
            page.items.map { dto: TrackDto ->
                dto.toTrack(ctx.origin, knownTrack(dto.id)).copy(favorite = true).also(::rememberTrack)
            },
            page.nextCursor,
        )
    }

    override suspend fun searchDomain(query: String, type: String, limit: Int, cursor: String?): SearchResults {
        if (query.isBlank()) return SearchResults()
        val ctx = context()
        val response = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.search(origin, token, query.trim(), type, effectiveLimit, cursor)
        }
        return SearchResults(
            tracks = response.tracks.map { dto ->
                dto.toTrack(ctx.origin, knownTrack(dto.id)).also(::rememberTrack)
            },
            albums = response.releases.map { it.toAlbum(ctx.origin).also(::rememberAlbum) },
            artists = response.artists.map { it.toArtist(ctx.origin).also(::rememberArtist) },
            nextTrackCursor = response.nextCursors.tracks,
            nextAlbumCursor = response.nextCursors.releases,
            nextArtistCursor = response.nextCursors.artists,
            counts = response.counts?.let { counts ->
                SearchCounts(
                    tracks = counts.tracks,
                    albums = counts.releases,
                    artists = counts.artists,
                )
            },
        )
    }

    /**
     * Fetch the three stats sections independently.
     *
     * A deployment that predates `/stats/catalog` still returns listening and
     * portable-state counts. Cancellation is never converted into a failed section.
     */
    /**
     * One portable listener-state read shared by the stats card and row badges.
     *
     * A short cache prevents the startup library reload from downloading the same
     * complete export twice. Explicit stats refresh forces a fresh read.
     */
    private suspend fun loadUserState(
        force: Boolean,
    ): org.melodee.android.live.api.UserStateExportDto = userStateLock.withLock {
        val cached = cachedUserState
        if (!force && cached != null &&
            System.currentTimeMillis() - cachedUserStateAtMillis < USER_STATE_CACHE_MILLIS
        ) {
            return cached
        }
        val ctx = context()
        val fresh = session.authorized { _, token -> api.userStateExport(ctx.origin, token) }
        cachedUserState = fresh
        cachedUserStateAtMillis = System.currentTimeMillis()
        fresh
    }

    override suspend fun listenerIndex(): ListenerIndex =
        loadUserState(force = false).document.toListenerIndex()

    override suspend fun accountAvatar(): Artwork? {
        val ctx = context()
        val principal = session.authorized { _, token -> api.principal(ctx.origin, token) }
        val revision = principal.avatarRevision ?: return null
        return Artwork.Remote(
            ctx.origin.api("api/v1/profile/avatar")
                .newBuilder()
                .addQueryParameter("revision", revision.toString())
                .build()
                .toString(),
        )
    }

    override suspend fun stats(): StatsSnapshot {
        val ctx = context()
        return coroutineScope {
            val timezone = listeningTimezone()
            val catalog = async { statSection { api.catalogStats(ctx.origin, it) } }
            val listening = async {
                statPagedSection(ctx, 10) { origin, token, limit ->
                    api.listeningStats(origin, token, timezone = timezone, limit = limit)
                }
            }
            val userState = async { statSection { loadUserState(force = true) } }

            val catalogResult = catalog.await()
            val listeningResult = listening.await()
            val userStateResult = userState.await()
            StatsSnapshot(
                catalog = catalogResult.getOrNull()?.toCatalogStats(),
                listening = listeningResult.getOrNull()?.toListeningStats(),
                userState = userStateResult.getOrNull()?.toUserStateSummary(),
                catalogUnavailable = catalogResult.isFailure,
                listeningUnavailable = listeningResult.isFailure,
                userStateUnavailable = userStateResult.isFailure,
                fetchedAtMillis = System.currentTimeMillis(),
            )
        }
    }

    /**
     * A PostgreSQL-recognised IANA name. Some devices report a fixed-offset id such as
     * `GMT-06:00`, which the server rejects; UTC is the safe report timezone in that case.
     */
    private fun listeningTimezone(): String {
        val id = ZoneId.systemDefault().id
        return if (id.startsWith("GMT") || id.startsWith("UTC+") || id.startsWith("UTC-")) "UTC" else id
    }

    private suspend fun <T> statSection(
        request: suspend (String) -> T,
    ): Result<T> = try {
        Result.success(session.authorized { _, token -> request(token) })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private suspend fun <T> statPagedSection(
        ctx: Ctx,
        requested: Int,
        request: suspend (ServerOrigin, String, Int) -> T,
    ): Result<T> = try {
        Result.success(pagedRead(ctx, requested, request))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    override suspend fun listenerState(trackId: String): ListenerState {
        val ctx = context()
        val dto = session.authorized { _, token -> api.listenerState(ctx.origin, token, trackId) }
        return ListenerState(
            favorite = dto.favorite,
            rating = (dto.rating ?: 0).coerceIn(0, 5),
            disliked = dto.disliked,
            pinned = dto.pinned,
        )
    }

    override suspend fun favoriteArtists(cursor: String?, limit: Int): Page<Artist> {
        val ctx = context()
        val page = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.favoriteArtists(origin, token, effectiveLimit, cursor)
        }
        return page.mapPage { dto: ArtistDto ->
            dto.toArtist(ctx.origin).copy(favorite = true).also(::rememberArtist)
        }
    }

    override suspend fun favoriteReleases(cursor: String?, limit: Int): Page<Album> {
        val ctx = context()
        val page = pagedRead(ctx, limit) { origin, token, effectiveLimit ->
            api.favoriteReleases(origin, token, effectiveLimit, cursor)
        }
        return page.mapPage { dto: org.melodee.android.live.api.ReleaseDto ->
            dto.toAlbum(ctx.origin).copy(favorite = true).also(::rememberAlbum)
        }
    }

    override suspend fun setArtistFavorite(artistId: String, favorite: Boolean) {
        val ctx = context()
        val updated = session.authorized { _, token ->
            if (favorite) api.setArtistFavorite(ctx.origin, token, artistId)
            else api.clearArtistFavorite(ctx.origin, token, artistId)
        }
        synchronized(this) {
            artistsById[artistId]?.let { artistsById[artistId] = it.copy(favorite = updated.favorite) }
        }
    }

    override suspend fun setReleaseFavorite(releaseId: String, favorite: Boolean) {
        val ctx = context()
        val updated = session.authorized { _, token ->
            if (favorite) api.setReleaseFavorite(ctx.origin, token, releaseId)
            else api.clearReleaseFavorite(ctx.origin, token, releaseId)
        }
        synchronized(this) {
            albumsById[releaseId]?.let { albumsById[releaseId] = it.copy(favorite = updated.favorite) }
        }
    }

    override suspend fun setArtistDislike(artistId: String, disliked: Boolean) {
        val ctx = context()
        session.authorized { _, token ->
            if (disliked) api.setArtistDislike(ctx.origin, token, artistId)
            else api.clearArtistDislike(ctx.origin, token, artistId)
        }
        synchronized(this) {
            artistsById[artistId]?.let { artistsById[artistId] = it.copy(disliked = disliked) }
        }
    }

    override suspend fun setReleaseDislike(releaseId: String, disliked: Boolean) {
        val ctx = context()
        session.authorized { _, token ->
            if (disliked) api.setReleaseDislike(ctx.origin, token, releaseId)
            else api.clearReleaseDislike(ctx.origin, token, releaseId)
        }
        synchronized(this) {
            albumsById[releaseId]?.let { albumsById[releaseId] = it.copy(disliked = disliked) }
        }
    }

    override suspend fun setTrackDislike(trackId: String, disliked: Boolean) {
        val ctx = context()
        session.authorized { _, token ->
            if (disliked) api.setTrackDislike(ctx.origin, token, trackId)
            else api.clearTrackDislike(ctx.origin, token, trackId)
        }
        synchronized(this) {
            tracksById[trackId]?.let { tracksById[trackId] = it.copy(disliked = disliked) }
        }
    }

    override suspend fun setArtistPin(artistId: String, pinned: Boolean) {
        val ctx = context()
        val state = session.authorized { _, token ->
            if (pinned) api.setArtistPin(ctx.origin, token, artistId)
            else api.clearArtistPin(ctx.origin, token, artistId)
        }
        synchronized(this) {
            artistsById[artistId]?.let { artistsById[artistId] = it.copy(pinned = state.pinned) }
        }
    }

    override suspend fun setReleasePin(releaseId: String, pinned: Boolean) {
        val ctx = context()
        val state = session.authorized { _, token ->
            if (pinned) api.setReleasePin(ctx.origin, token, releaseId)
            else api.clearReleasePin(ctx.origin, token, releaseId)
        }
        synchronized(this) {
            albumsById[releaseId]?.let { albumsById[releaseId] = it.copy(pinned = state.pinned) }
        }
    }

    override suspend fun setTrackPin(trackId: String, pinned: Boolean) {
        val ctx = context()
        val state = session.authorized { _, token ->
            if (pinned) api.setTrackPin(ctx.origin, token, trackId)
            else api.clearTrackPin(ctx.origin, token, trackId)
        }
        synchronized(this) {
            tracksById[trackId]?.let { tracksById[trackId] = it.copy(pinned = state.pinned) }
        }
    }

    override suspend fun setArtistRating(artistId: String, rating: Int) {
        require(rating in 0..5)
        val ctx = context()
        session.authorized { _, token ->
            if (rating == 0) api.clearArtistRating(ctx.origin, token, artistId)
            else api.setArtistRating(ctx.origin, token, artistId, rating)
        }
        synchronized(this) {
            artistsById[artistId]?.let { artistsById[artistId] = it.copy(rating = rating) }
        }
    }

    override suspend fun setReleaseRating(releaseId: String, rating: Int) {
        require(rating in 0..5)
        val ctx = context()
        session.authorized { _, token ->
            if (rating == 0) api.clearReleaseRating(ctx.origin, token, releaseId)
            else api.setReleaseRating(ctx.origin, token, releaseId, rating)
        }
        synchronized(this) {
            albumsById[releaseId]?.let { albumsById[releaseId] = it.copy(rating = rating) }
        }
    }

    override suspend fun setFavorite(trackId: String, favorite: Boolean) {
        val ctx = context()
        val updated = session.authorized { _, token ->
            if (favorite) api.setFavorite(ctx.origin, token, trackId)
            else api.clearFavorite(ctx.origin, token, trackId)
        }
        synchronized(this) {
            tracksById[trackId]?.let { tracksById[trackId] = it.copy(favorite = updated.favorite) }
            albumTracks.replaceAll { _, list ->
                list.map { if (it.id == trackId) it.copy(favorite = updated.favorite) else it }
            }
        }
    }

    override suspend fun setTrackRating(trackId: String, rating: Int) {
        require(rating in 0..5)
        val ctx = context()
        session.authorized { _, token ->
            if (rating == 0) api.clearRating(ctx.origin, token, trackId)
            else api.setRating(ctx.origin, token, trackId, rating)
        }
        synchronized(this) {
            tracksById[trackId]?.let { tracksById[trackId] = it.copy(rating = rating) }
            albumTracks.replaceAll { _, list ->
                list.map { if (it.id == trackId) it.copy(rating = rating) else it }
            }
        }
    }

    // -- Internals ---------------------------------------------------------

    override suspend fun resolveTrackContext(track: Track): Track {
        var enriched = synchronized(this) { tracksById[track.id] } ?: track
        if (enriched.artist.isBlank() || enriched.albumId.isBlank() || enriched.albumTitle.isBlank()) {
            runCatching { fetchTrackDetail(track.id) }.getOrNull()?.let { enriched = it }
        }
        if (enriched.albumId.isNotBlank() &&
            (enriched.releaseYear == 0 || enriched.artwork is Artwork.Local)
        ) {
            val cachedRelease = synchronized(this) { albumsById[enriched.albumId] }
            (cachedRelease ?: runCatching { album(enriched.albumId) }.getOrNull())?.let { release ->
                enriched = enriched.copy(
                    artist = enriched.artist.ifBlank { release.artist },
                    artistId = enriched.artistId.ifBlank { release.artistId },
                    albumTitle = enriched.albumTitle.ifBlank { release.title },
                    releaseYear = release.originalYear,
                    artwork = release.artwork,
                )
            }
        }
        rememberTrack(enriched)
        return enriched
    }

    private suspend fun fetchTrackDetail(id: String): Track? {
        val ctx = context()
        val detail = session.authorized { _, token -> api.track(ctx.origin, token, id) }
        val fallback = synchronized(this) { tracksById[id] }
        val track = detail.toTrack(ctx.origin, fallback)
        rememberTrack(track)
        return track
    }

    private fun knownTrack(id: String): Track? = synchronized(this) { tracksById[id] }
    private fun knownAlbum(id: String): Album? = synchronized(this) { albumsById[id] }
    private fun knownArtist(id: String): Artist? = synchronized(this) { artistsById[id] }
    private fun knownPlaylist(id: String): Playlist? = synchronized(this) { playlistsById[id] }

    private fun rememberTrack(track: Track) {
        synchronized(this) { tracksById[track.id] = track }
    }

    private fun rememberAlbum(album: Album) {
        synchronized(this) { albumsById[album.id] = album }
    }

    private fun rememberArtist(artist: Artist) {
        synchronized(this) { artistsById[artist.id] = artist }
    }

    private fun rememberPlaylist(playlist: Playlist) {
        synchronized(this) { playlistsById[playlist.id] = playlist }
    }

    private fun mediaItem(track: Track, ctx: Ctx): MediaItem =
        LiveMediaItems.mediaItem(track, streamIdentity(track, ctx.account, ctx.origin.id))

    /** Convenience for call sites that already ran [context] indirectly. */
    private fun mediaItemFor(track: Track): MediaItem {
        val scope = currentScope()
        val server = currentOrigin()
        require(scope != null && server != null) {
            "A catalog context must be resolved before building playable items"
        }
        return LiveMediaItems.mediaItem(track, streamIdentity(track, scope, server.id))
    }

    private fun albumNode(album: Album): MediaItem = node(
        ALBUM_PREFIX + album.id, album.title, album.artist,
        (album.artwork as? Artwork.Remote)?.url,
    )

    private fun artistNode(artist: Artist): MediaItem = node(
        ARTIST_PREFIX + artist.id, artist.name,
        artist.releaseCount.takeIf { it > 0 }?.let { if (it == 1) "1 album" else "$it albums" },
        (artist.artwork as? Artwork.Remote)?.url,
    )

    internal fun playlistNode(playlist: Playlist): MediaItem = node(
        PLAYLIST_PREFIX + playlist.id, playlist.title,
        playlistSubtitle(playlist),
        (playlist.artwork as? Artwork.Remote)?.url,
    )

    /** Numeric resource form keeps the drawables visible to resource shrinking/lint. */
    private fun resourceArtwork(@androidx.annotation.DrawableRes id: Int): String =
        "android.resource://${BuildConfig.APPLICATION_ID}/$id"

    private fun node(id: String, title: String, subtitle: String? = null, artwork: String? = null): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setArtworkUri(artwork?.let(Uri::parse))
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .build(),
            ).build()

    companion object {
        const val ROOT = "live:root"
        const val HOME = "live:home"
        const val LIBRARY = "live:library"
        const val ALBUMS = "live:albums"
        const val ARTISTS = "live:artists"
        const val SONGS = "live:songs"
        const val PLAYLISTS = "live:playlists"
        const val FAVORITES = "live:favorites"
        const val TRACK_PREFIX = "live:track:"
        const val ALBUM_PREFIX = "live:album:"
        const val ARTIST_PREFIX = "live:artist:"
        const val PLAYLIST_PREFIX = "live:playlist:"
        private const val MIN_PAGE_FETCHES_PER_REQUEST = 16
        private const val MAX_PAGE_FETCHES_PER_REQUEST = 1_024
        private const val MAX_SEARCH_PAGE_FETCHES_PER_REQUEST = 4_096
        private const val MIN_LOOKUP_FETCHES = 8
        private const val USER_STATE_CACHE_MILLIS = 30_000L
    }
}
