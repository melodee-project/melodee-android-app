package org.melodee.android.playback

import android.app.Application
import android.content.ComponentName
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.melodee.android.MelodeeApplication
import org.melodee.android.catalog.LiveMediaItems
import org.melodee.android.catalog.MusicCatalog
import org.melodee.android.data.UserSettings
import org.melodee.android.live.auth.DeviceLoginPrompt
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.live.auth.supportsCatalogSort
import org.melodee.android.model.Album
import org.melodee.android.model.AlbumSort
import org.melodee.android.model.Artwork
import org.melodee.android.model.Artist
import org.melodee.android.model.ArtistRelationship
import org.melodee.android.model.ArtistSort
import org.melodee.android.model.HomeFeed
import org.melodee.android.model.disallows
import org.melodee.android.model.Page
import org.melodee.android.model.Playlist
import org.melodee.android.model.QueueContext
import org.melodee.android.model.SearchPolicy
import org.melodee.android.model.SearchResults
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.model.shuffleMixModeFor
import org.melodee.android.model.StatsSnapshot
import org.melodee.android.model.Track
import org.melodee.android.model.isDynamicPlaylist
import org.melodee.core.auth.AuthenticationState
import org.melodee.core.mix.ShuffleMixPolicy
import org.melodee.core.paging.CursorPage
import org.melodee.core.paging.CursorPageState
import org.melodee.core.paging.CursorPager

data class PlaybackUiState(
    val connected: Boolean = false,
    val current: Track? = null,
    val queue: List<Track> = emptyList(),
    val queueOrder: List<Int> = emptyList(),
    val currentIndex: Int = 0,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val error: String? = null,
)

/** Updates only high-frequency playback progress; queue lists keep their identity. */
internal fun PlaybackUiState.withPlaybackProgress(
    isPlaying: Boolean,
    isBuffering: Boolean,
    positionMs: Long,
    durationMs: Long,
): PlaybackUiState = copy(
    connected = true,
    isPlaying = isPlaying,
    isBuffering = isBuffering,
    positionMs = positionMs,
    durationMs = durationMs,
)

data class LibraryUiState(
    val loading: Boolean = true,
    val authChecked: Boolean = false,
    val signedIn: Boolean = false,
    val accountName: String? = null,
    val avatar: Artwork? = null,
    val home: HomeFeed = HomeFeed(),
    val listenerIndex: org.melodee.android.model.ListenerIndex =
        org.melodee.android.model.ListenerIndex(),
    /** Resolved artist/release/year/cover context for summary tracks. */
    val trackContexts: Map<String, Track> = emptyMap(),
    val stats: StatsSnapshot? = null,
    val statsLoading: Boolean = false,
    val statsError: String? = null,
    val albums: CursorPageState<Album> = CursorPageState(),
    val artists: CursorPageState<Artist> = CursorPageState(),
    /** Historical server order unless the listener explicitly chooses a sort. */
    val albumSort: AlbumSort = AlbumSort.LIBRARY_ORDER,
    val artistSort: ArtistSort = ArtistSort.LIBRARY_ORDER,
    val playlists: CursorPageState<Playlist> = CursorPageState(),
    val tracks: CursorPageState<Track> = CursorPageState(),
    val favorites: CursorPageState<Track> = CursorPageState(),
    /**
     * Session-authoritative Favorite/Dislike toggles that succeeded on the server.
     *
     * Rows can be dropped from a list (for example the Favorites page after an
     * unfavorite) or arrive as stale snapshots, so this outranks any row copy when
     * rendering the track-action state.
     */
    val trackFavoriteOverrides: Map<String, Boolean> = emptyMap(),
    val trackDislikeOverrides: Map<String, Boolean> = emptyMap(),
    val favoriteArtists: CursorPageState<Artist> = CursorPageState(),
    val favoriteReleases: List<Album> = emptyList(),
    val favoriteReleasesLoading: Boolean = false,
    val favoriteReleasesError: String? = null,
    val pinnedAlbums: List<Album> = emptyList(),
    val pinnedAlbumsLoading: Boolean = false,
    val pinnedAlbumsError: String? = null,
    val homeFeature: Album? = null,
    val selectedAlbum: Album? = null,
    val selectedPlaylist: Playlist? = null,
    val selectedArtist: Artist? = null,
    val selectedArtistRelationships: List<ArtistRelationship> = emptyList(),
    val selectedAlbumTracks: List<Track> = emptyList(),
    val selectedPlaylistTracks: List<Track> = emptyList(),
    val selectedPlaylistHasMore: Boolean = false,
    val artistReleases: CursorPageState<Album> = CursorPageState(),
    val selectionLoading: Boolean = false,
    val selectionError: String? = null,
    val search: SearchResults = SearchResults(),
    val searchQuery: String = "",
    /** Debounce or request in flight; keeps the previous results visible. */
    val searchPending: Boolean = false,
    /** The network request itself is in flight. */
    val searchLoading: Boolean = false,
    val searchError: String? = null,
    val hasMoreSearchTracks: Boolean = false,
    val hasMoreSearchReleases: Boolean = false,
    val hasMoreSearchArtists: Boolean = false,
    val credentialKind: String = "DEVICE",
    val credentialExpiresAtMillis: Long = 0,
    val credentialScopes: Set<String> = emptySet(),
    val serverInfo: org.melodee.android.live.auth.ServerInfo =
        org.melodee.android.live.auth.ServerInfo(),
    val error: String? = null,
)

/**
 * Applies one authoritative favorite toggle to every loaded view of a track.
 *
 * This deliberately avoids a library reload: the server toggle has already
 * succeeded, so only the matching summaries and the favorites page change. Detail
 * selections and their tracks stay intact, and unloaded cursor pages remain
 * unloaded.
 */
internal fun LibraryUiState.withTrackFavorite(track: Track, favorite: Boolean): LibraryUiState {
    fun List<Track>.updated(): List<Track> = map { item ->
        if (item.id == track.id) item.copy(favorite = favorite) else item
    }
    val favoritesItems = if (favorite) {
        listOf(track.copy(favorite = true)) + favorites.items.filter { it.id != track.id }
    } else {
        favorites.items.filter { it.id != track.id }
    }
    return copy(
        favorites = favorites.copy(items = favoritesItems),
        tracks = tracks.copy(items = tracks.items.updated()),
        selectedAlbumTracks = selectedAlbumTracks.updated(),
        selectedPlaylistTracks = selectedPlaylistTracks.updated(),
        home = home.copy(recentTracks = home.recentTracks.updated()),
        search = search.copy(tracks = search.tracks.updated()),
        trackFavoriteOverrides = trackFavoriteOverrides + (track.id to favorite),
        listenerIndex = listenerIndex.copy(
            favoriteTracks = if (favorite) listenerIndex.favoriteTracks + track.id
            else listenerIndex.favoriteTracks - track.id,
        ),
    )
}

internal fun LibraryUiState.withTrackDislike(track: Track, disliked: Boolean): LibraryUiState =
    copy(
        trackDislikeOverrides = trackDislikeOverrides + (track.id to disliked),
        listenerIndex = listenerIndex.copy(
            dislikedTracks = if (disliked) listenerIndex.dislikedTracks + track.id
            else listenerIndex.dislikedTracks - track.id,
        ),
    )

internal fun LibraryUiState.withTrackRating(trackId: String, rating: Int): LibraryUiState =
    copy(
        listenerIndex = listenerIndex.copy(
            trackRatings = if (rating == 0) listenerIndex.trackRatings - trackId
            else listenerIndex.trackRatings + (trackId to rating),
        ),
    )

internal fun LibraryUiState.withReleaseFavorite(releaseId: String, favorite: Boolean): LibraryUiState =
    copy(
        listenerIndex = listenerIndex.copy(
            favoriteReleases = if (favorite) listenerIndex.favoriteReleases + releaseId
            else listenerIndex.favoriteReleases - releaseId,
        ),
    )

internal fun LibraryUiState.withReleaseDislike(releaseId: String, disliked: Boolean): LibraryUiState =
    copy(
        listenerIndex = listenerIndex.copy(
            dislikedReleases = if (disliked) listenerIndex.dislikedReleases + releaseId
            else listenerIndex.dislikedReleases - releaseId,
        ),
    )

internal fun LibraryUiState.withArtistFavorite(artistId: String, favorite: Boolean): LibraryUiState =
    copy(
        listenerIndex = listenerIndex.copy(
            favoriteArtists = if (favorite) listenerIndex.favoriteArtists + artistId
            else listenerIndex.favoriteArtists - artistId,
        ),
    )

internal fun LibraryUiState.withArtistDislike(artistId: String, disliked: Boolean): LibraryUiState =
    copy(
        listenerIndex = listenerIndex.copy(
            dislikedArtists = if (disliked) listenerIndex.dislikedArtists + artistId
            else listenerIndex.dislikedArtists - artistId,
        ),
    )

internal fun LibraryUiState.withReleasePin(releaseId: String, pinned: Boolean): LibraryUiState =
    copy(
        listenerIndex = listenerIndex.copy(
            pinnedReleases = if (pinned) listenerIndex.pinnedReleases + releaseId
            else listenerIndex.pinnedReleases - releaseId,
        ),
    )

private const val PAGE_SIZE = 25
private const val FAVORITE_RELEASE_LIMIT = 50
private const val PINNED_ALBUM_LIMIT = 50
private const val TRACK_CONTEXT_LIMIT = 500


class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MelodeeApplication
    private val container = app.container
    private var activeCatalog: MusicCatalog = container.liveCatalog
    private val trackRatingOverrides = mutableMapOf<String, Int>()
    private val pinnedOverrides = mutableMapOf<String, Boolean>()
    private val listenerStateLoaded = mutableSetOf<String>()
    private val contextRequests = mutableSetOf<String>()
    private val contextSemaphore = Semaphore(4)

    private val listenerGeneration = ListenerRequestGeneration()

    /** Whether the current playlist cursor chain is allowed to request list counts. */
    private var playlistIncludeDynamicCounts = false

    val settings = app.preferences.settings.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), UserSettings(),
    )
    private val mutableState = MutableStateFlow(PlaybackUiState())
    val state = mutableState.asStateFlow()
    private val mutableLibrary = MutableStateFlow(LibraryUiState())
    val library = mutableLibrary.asStateFlow()

    private var controller: MediaController? = null
    private var libraryJob: Job? = null
    private var statsJob: Job? = null
    private var searchJob: Job? = null
    private var selectionJob: Job? = null
    private var signInJob: Job? = null
    private var playlistRefreshJob: Job? = null
    private var homePlaylistRefreshJob: Job? = null
    private var homePlaylistRefreshGeneration = 0L
    private var albumSortJob: Job? = null
    private var artistSortJob: Job? = null
    private var favoriteReleasesJob: Job? = null
    private var pinnedAlbumsJob: Job? = null
    private var homeFeatureJob: Job? = null
    private var shuffleMixJob: Job? = null
    private var lastPlaybackError: String? = null
    private val signInCancelled = AtomicBoolean(false)
    private var searchGeneration = 0L
    private var lastSearchQuery = ""
    private var statsGeneration = 0L
    private val playlistRefreshes = PlaylistRefreshGeneration()

    private val albumPager = CursorPager<Album> { cursor ->
        val server = mutableLibrary.value.serverInfo
        val sort = mutableLibrary.value.albumSort.takeIf { server.supportsCatalogSort }
        activeCatalog.albums(
            cursor,
            PAGE_SIZE,
            sort?.apiSort,
            sort?.apiDirection,
        ).asCursorPage()
    }
    private val artistPager = CursorPager<Artist> { cursor ->
        val server = mutableLibrary.value.serverInfo
        val sort = mutableLibrary.value.artistSort.takeIf { server.supportsCatalogSort }
        activeCatalog.artists(
            cursor,
            PAGE_SIZE,
            sort?.apiSort,
            sort?.apiDirection,
        ).asCursorPage()
    }
    private val playlistPager = CursorPager<Playlist> { cursor ->
        playlistPage(cursor, playlistIncludeDynamicCounts).asCursorPage()
    }
    private val trackPager = CursorPager<Track> { cursor ->
        activeCatalog.tracks(cursor, PAGE_SIZE).asCursorPage()
    }
    private val favoritePager = CursorPager<Track> { cursor ->
        activeCatalog.favorites(cursor, PAGE_SIZE).asCursorPage()
    }
    private val favoriteArtistPager = CursorPager<Artist> { cursor ->
        activeCatalog.favoriteArtists(cursor, PAGE_SIZE).asCursorPage()
    }
    private val artistReleasePager = CursorPager<Album> { cursor -> currentArtistReleases(cursor).asCursorPage() }

    private val controllerFuture = MediaController.Builder(
        app,
        SessionToken(app, ComponentName(app, PlaybackService::class.java)),
    ).buildAsync()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (lastPlaybackError != null && player.playerError == null && player.isPlaying) {
                if (mutableState.value.error == lastPlaybackError) {
                    mutableState.value = mutableState.value.copy(error = null)
                }
                lastPlaybackError = null
            }
            val structural = !mutableState.value.connected || events.containsAny(
                Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
            )
            update(rebuildQueue = structural)
        }
        override fun onPlayerError(error: PlaybackException) {
            val message = friendlyPlaybackError(error)
            lastPlaybackError = message
            mutableState.value = mutableState.value.copy(error = message)
        }
    }

    init {
        controllerFuture.addListener({
            if (!controllerFuture.isCancelled) {
                try {
                    controller = controllerFuture.get().also { it.addListener(listener) }
                    update()
                } catch (_: Exception) {
                    mutableState.value = mutableState.value.copy(
                        error = "Couldn't connect to the player. Reopen Melodee to retry.",
                    )
                }
            }
        }, ContextCompat.getMainExecutor(app))
        viewModelScope.launch {
            container.accountFlow.distinctUntilChanged().collect {
                listenerGeneration.accountChanged()
                trackRatingOverrides.clear()
                pinnedOverrides.clear()
                listenerStateLoaded.clear()
                contextRequests.clear()
                mutableLibrary.value = mutableLibrary.value
                    .withClearedTrackOverrides()
                    .copy(trackContexts = emptyMap())
                reloadLibrary()
            }
        }
        viewModelScope.launch {
            container.serverInfo.collect { info ->
                mutableLibrary.value = mutableLibrary.value.copy(serverInfo = info)
            }
        }
        viewModelScope.launch {
            container.listenerStateRevision.collect {
                mutableLibrary.value = mutableLibrary.value.invalidateDynamicPlaylistCounts()
            }
        }
        viewModelScope.launch {
            container.session.authState.collect { authState ->
                val account = container.session.currentAccount()
                val needsLogin = authState == AuthenticationState.SIGNED_OUT ||
                    authState == AuthenticationState.REAUTHENTICATION_REQUIRED ||
                    authState == AuthenticationState.ROTATION_OUTCOME_UNKNOWN
                mutableLibrary.value = mutableLibrary.value.copy(
                    signedIn = account != null && !needsLogin,
                    accountName = account?.username,
                    error = when (authState) {
                        AuthenticationState.REAUTHENTICATION_REQUIRED -> "Sign in again to continue"
                        AuthenticationState.ROTATION_OUTCOME_UNKNOWN ->
                            "Your sign-in could not be confirmed. Sign in again."
                        else -> mutableLibrary.value.error
                    },
                )
            }
        }
        viewModelScope.launch {
            while (isActive) { delay(250); update(rebuildQueue = false) }
        }
    }

    private fun <T> Page<T>.asCursorPage(): CursorPage<T> = CursorPage(items, nextCursor)

    /**
     * One playlist page. List counts are a point-in-time server summary; if the
     * listener state changed while the request was in flight, discard those counts
     * rather than displaying a value that is already known to be stale.
     */
    private suspend fun playlistPage(cursor: String?, includeCounts: Boolean): Page<Playlist> {
        val listenerRevision = container.listenerStateRevision.value
        val requestCounts = includeCounts && mutableLibrary.value.serverInfo.playlistListCounts
        val page = activeCatalog.playlists(cursor, PAGE_SIZE, requestCounts)
        if (container.listenerStateRevision.value == listenerRevision) return page
        return page.copy(items = page.items.map(Playlist::withoutDynamicCount))
    }

    private suspend fun currentArtistReleases(cursor: String?): Page<Album> {
        val artist = mutableLibrary.value.selectedArtist ?: return Page.empty()
        return activeCatalog.artistReleases(artist.id, cursor, PAGE_SIZE)
    }

    private fun reloadLibrary() {
        listenerGeneration.libraryReloaded()
        libraryJob?.cancel()
        statsJob?.cancel()
        playlistRefreshJob?.cancel()
        homePlaylistRefreshJob?.cancel()
        homePlaylistRefreshGeneration += 1
        albumSortJob?.cancel()
        artistSortJob?.cancel()
        statsGeneration++
        playlistIncludeDynamicCounts = false
        listenerStateLoaded.clear()
        trackRatingOverrides.clear()
        pinnedOverrides.clear()
        val playlistGeneration = playlistRefreshes.next()
        playlistPager.begin(playlistGeneration)
        libraryJob = viewModelScope.launch {
            mutableLibrary.value = mutableLibrary.value.withClearedTrackOverrides().copy(
                loading = true, error = null, avatar = null, selectedAlbum = null, selectedPlaylist = null,
                selectedArtist = null, selectedArtistRelationships = emptyList(),
                selectedPlaylistTracks = emptyList(),
                selectionLoading = false, selectionError = null,
                stats = null, statsLoading = true, statsError = null,
                listenerIndex = org.melodee.android.model.ListenerIndex(),
                favoriteReleases = emptyList(), favoriteReleasesLoading = false,
                favoriteReleasesError = null,
                pinnedAlbums = emptyList(), pinnedAlbumsLoading = false,
                pinnedAlbumsError = null, homeFeature = null,
            )
            try {
                val account = container.session.currentAccount()
                if (account == null) {
                    mutableLibrary.value = LibraryUiState(loading = false, authChecked = true, signedIn = false)
                    return@launch
                }
                activeCatalog = container.liveCatalog
                activeCatalog.clearCaches()
                val generation = System.nanoTime()
                albumPager.begin(generation)
                artistPager.begin(generation)
                trackPager.begin(generation)
                favoritePager.begin(generation)
                favoriteArtistPager.begin(generation)
                val metadata = container.session.credentialMetadata()
                val home = runCatching { activeCatalog.home() }.getOrElse { HomeFeed() }
                val avatar = runCatching { activeCatalog.accountAvatar() }.getOrNull()
                mutableLibrary.value = mutableLibrary.value.copy(
                    loading = false, authChecked = true, signedIn = true,
                    accountName = account.username, avatar = avatar, home = home,
                    albums = CursorPageState(), artists = CursorPageState(),
                    playlists = CursorPageState(), tracks = CursorPageState(),
                    favorites = CursorPageState(), favoriteArtists = CursorPageState(),
                    credentialKind = metadata.kind,
                    credentialExpiresAtMillis = metadata.expiresAtMillis,
                    credentialScopes = metadata.scopes,
                )
                refreshStats()
                val index = runCatching { activeCatalog.listenerIndex() }.getOrNull()
                if (index != null) {
                    mutableLibrary.value = mutableLibrary.value.copy(listenerIndex = index)
                }
                refreshFavoriteReleases()
                refreshPinnedAlbums()
                refreshHomeFeature()
                firstPage(albumPager) { mutableLibrary.value = mutableLibrary.value.copy(albums = it) }
                firstPage(artistPager) { mutableLibrary.value = mutableLibrary.value.copy(artists = it) }
                loadPlaylistsPage(playlistGeneration)
                firstPage(trackPager) { mutableLibrary.value = mutableLibrary.value.copy(tracks = it) }
                firstPage(favoritePager) { mutableLibrary.value = mutableLibrary.value.copy(favorites = it) }
                firstPage(favoriteArtistPager) {
                    mutableLibrary.value = mutableLibrary.value.copy(favoriteArtists = it)
                }
            } catch (error: Exception) {
                mutableLibrary.value = mutableLibrary.value.copy(
                    loading = false, authChecked = true, error = libraryError(error),
                )
            }
        }
    }

    /**
     * Refresh only the playlist first page and sync Home's playlist strip.
     *
     * This is intentionally narrower than [refresh] so opening the Playlists tab or
     * tapping refresh cannot reset the rest of the loaded library. A generation token
     * plus cancellation means only the newest request may update state; a failure
     * keeps the previous playlist rows visible and reports the error.
     */
    fun refreshPlaylists(includeDynamicCounts: Boolean = false) {
        if (!mutableLibrary.value.signedIn) return
        val generation = playlistRefreshes.next()
        playlistRefreshJob?.cancel()
        playlistPager.begin(generation)
        playlistIncludeDynamicCounts = includeDynamicCounts
        mutableLibrary.value = mutableLibrary.value.playlistRefreshStarted(generation)
        playlistRefreshJob = viewModelScope.launch {
            loadPlaylistsPage(generation, includeDynamicCounts)
        }
    }

    /**
     * Refresh Home's playlist strip without requesting counts or replacing the
     * count-bearing Library → Playlists chain.
     */
    fun refreshHomePlaylists() {
        if (!mutableLibrary.value.signedIn) return
        val generation = ++homePlaylistRefreshGeneration
        homePlaylistRefreshJob?.cancel()
        homePlaylistRefreshJob = viewModelScope.launch {
            try {
                val page = activeCatalog.playlists(null, PAGE_SIZE, includeDynamicCounts = false)
                if (generation != homePlaylistRefreshGeneration) return@launch
                mutableLibrary.value = mutableLibrary.value.withRefreshedHomePlaylists(page.items)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == homePlaylistRefreshGeneration) {
                    mutableLibrary.value = mutableLibrary.value.copy(error = libraryError(error))
                }
            }
        }
    }

    private suspend fun loadPlaylistsPage(generation: Long, includeDynamicCounts: Boolean = false) {
        if (!playlistRefreshes.isCurrent(generation)) return
        mutableLibrary.value = mutableLibrary.value.playlistRefreshStarted(generation)
        try {
            // Fetch directly rather than through CursorPager.first(): the pager is
            // reset for the new generation so Show more starts from this page, but a
            // direct read keeps this path independent of any other pager load.
            val page = playlistPage(null, includeDynamicCounts)
            if (!playlistRefreshes.isCurrent(generation)) return
            mutableLibrary.value = mutableLibrary.value.withRefreshedPlaylists(
                generation = generation,
                activeGeneration = playlistRefreshes.current,
                items = page.items,
                nextCursor = page.nextCursor,
                endReached = page.nextCursor == null,
            ) ?: return
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!playlistRefreshes.isCurrent(generation)) return
            mutableLibrary.value = mutableLibrary.value.withPlaylistRefreshFailure(
                generation = generation,
                activeGeneration = playlistRefreshes.current,
                message = libraryError(error),
            ) ?: return
        }
    }

    /**
     * Append a track to an owned playlist.
     *
     * A revision conflict means another client changed the playlist; refresh the
     * detail once and retry with the new revision instead of overwriting blindly.
     */
    suspend fun addTrackToPlaylist(playlistId: String, trackId: String): Result<Unit> = runCatching {
        val first = mutableLibrary.value.playlists.items.firstOrNull { it.id == playlistId }
            ?: mutableLibrary.value.selectedPlaylist?.takeIf { it.id == playlistId }
            ?: activeCatalog.playlist(playlistId)
            ?: error("Playlist not found")
        try {
            activeCatalog.addPlaylistEntry(playlistId, first.revision, trackId)
        } catch (conflict: Exception) {
            if (conflict !is org.melodee.android.live.api.ApiException || conflict.statusCode != 409) {
                throw conflict
            }
            val refreshed = activeCatalog.playlist(playlistId) ?: throw conflict
            activeCatalog.addPlaylistEntry(playlistId, refreshed.revision, trackId)
        }
        refreshPlaylists()
    }

    suspend fun createPlaylistWithTrack(title: String, trackId: String): Result<String> = runCatching {
        require(title.trim().isNotEmpty()) { "Give the playlist a name." }
        val id = activeCatalog.createPlaylistWithTrack(title, trackId)
        refreshPlaylists()
        id
    }

    /**
     * Refresh catalog, listening and portable user-state counters.
     *
     * Each request carries no-cache headers, so this is a fresh server read rather
     * than a cached envelope. The previous values stay visible if the refresh fails;
     * [LibraryUiState.statsError] marks them as not current.
     */
    /** Refresh the version labels shown in About. No-op while signed out. */
    fun refreshServerInfo() {
        if (!mutableLibrary.value.signedIn) return
        container.refreshServerInfo()
    }

    /**
     * Load favorite releases for the Library favorites section.
     *
     * Newer servers expose the page directly; on an older deployment the portable
     * listener export still names the favorite release ids, so a bounded number of
     * release details are resolved instead of pretending the section is empty.
     */
    fun refreshFavoriteReleases() {
        if (!mutableLibrary.value.signedIn) return
        favoriteReleasesJob?.cancel()
        favoriteReleasesJob = viewModelScope.launch {
            mutableLibrary.value = mutableLibrary.value.copy(
                favoriteReleasesLoading = true,
                favoriteReleasesError = null,
            )
            try {
                val server = mutableLibrary.value.serverInfo
                val albums = if (server.favoritesReleases) {
                    activeCatalog.favoriteReleases(null, FAVORITE_RELEASE_LIMIT).items
                } else {
                    mutableLibrary.value.listenerIndex.favoriteReleases
                        .take(FAVORITE_RELEASE_LIMIT)
                        .mapNotNull { id ->
                            runCatching { activeCatalog.album(id) }.getOrNull()
                        }
                }
                mutableLibrary.value = mutableLibrary.value.copy(
                    favoriteReleases = albums.distinctBy(Album::id),
                    favoriteReleasesLoading = false,
                    favoriteReleasesError = null,
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableLibrary.value = mutableLibrary.value.copy(
                    favoriteReleasesLoading = false,
                    favoriteReleasesError = libraryError(error),
                )
            }
        }
    }

    /** Re-read the three favorite categories shown by Library → Favorites. */
    fun refreshFavorites() {
        if (!mutableLibrary.value.signedIn) return
        val generation = System.nanoTime()
        favoritePager.begin(generation)
        favoriteArtistPager.begin(generation)
        viewModelScope.launch {
            firstPage(favoritePager) { mutableLibrary.value = mutableLibrary.value.copy(favorites = it) }
            firstPage(favoriteArtistPager) {
                mutableLibrary.value = mutableLibrary.value.copy(favoriteArtists = it)
            }
        }
        refreshFavoriteReleases()
    }

    /**
     * Resolve the pinned release ids from portable state into album tiles.
     *
     * Albums are cursor-paged, so a pinned album may live far beyond the first
     * page. Resolving the ids directly is the only way to guarantee every pinned
     * album appears first without a server-side pinned sort.
     */
    fun refreshPinnedAlbums() {
        if (!mutableLibrary.value.signedIn) return
        pinnedAlbumsJob?.cancel()
        pinnedAlbumsJob = viewModelScope.launch {
            val ids = mutableLibrary.value.listenerIndex.pinnedReleases
            mutableLibrary.value = mutableLibrary.value.copy(
                pinnedAlbumsLoading = ids.isNotEmpty(),
                pinnedAlbumsError = null,
            )
            try {
                val albums = ids.take(PINNED_ALBUM_LIMIT).mapNotNull { id ->
                    runCatching { activeCatalog.album(id) }.getOrNull()
                }
                mutableLibrary.value = mutableLibrary.value.copy(
                    pinnedAlbums = albums.distinctBy(Album::id),
                    pinnedAlbumsLoading = false,
                    pinnedAlbumsError = null,
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableLibrary.value = mutableLibrary.value.copy(
                    pinnedAlbumsLoading = false,
                    pinnedAlbumsError = libraryError(error),
                )
            }
        }
    }

    /**
     * Resolve Home's "From Your Library" release: a random favorite release, else
     * the release with the most favorited/rated tracks, else the existing
     * recent/first-album fallback in the screen.
     */
    fun refreshHomeFeature() {
        if (!mutableLibrary.value.signedIn) return
        homeFeatureJob?.cancel()
        homeFeatureJob = viewModelScope.launch {
            val id = org.melodee.android.model.chooseHomeFeatureRelease(
                mutableLibrary.value.listenerIndex,
            ) ?: run {
                mutableLibrary.value = mutableLibrary.value.copy(homeFeature = null)
                return@launch
            }
            val cached = mutableLibrary.value.favoriteReleases
                .firstOrNull { it.id == id }
                ?: mutableLibrary.value.pinnedAlbums.firstOrNull { it.id == id }
            val album = cached ?: runCatching { activeCatalog.album(id) }.getOrNull()
            if (album != null) {
                mutableLibrary.value = mutableLibrary.value.copy(homeFeature = album)
            }
        }
    }

    fun refreshStats() {
        val generation = ++statsGeneration
        statsJob?.cancel()
        val catalog = activeCatalog
        mutableLibrary.value = mutableLibrary.value.copy(statsLoading = true, statsError = null)
        statsJob = viewModelScope.launch {
            try {
                val snapshot = catalog.stats()
                if (generation != statsGeneration) return@launch
                if (!snapshot.hasAny) {
                    mutableLibrary.value = mutableLibrary.value.copy(
                        statsLoading = false,
                        statsError = "Could not load statistics. Tap refresh to try again.",
                    )
                } else {
                    mutableLibrary.value = mutableLibrary.value.copy(
                        stats = snapshot, statsLoading = false, statsError = null,
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation != statsGeneration) return@launch
                mutableLibrary.value = mutableLibrary.value.copy(
                    statsLoading = false,
                    statsError = libraryError(error),
                )
            }
        }
    }

    private suspend fun <T> firstPage(pager: CursorPager<T>, apply: (CursorPageState<T>) -> Unit) {
        apply(CursorPageState(loading = true))
        when (val result = pager.first()) {
            is CursorPager.LoadResult.Loaded -> apply(
                CursorPageState(
                    items = result.items, nextCursor = result.nextCursor,
                    endReached = result.endReached, loading = false,
                    generation = result.generation,
                ),
            )
            is CursorPager.LoadResult.Failed -> apply(
                CursorPageState(
                    loading = false,
                    error = libraryError(result.error),
                    generation = result.generation,
                ),
            )
            else -> Unit
        }
    }

    private fun <T> more(
        pager: CursorPager<T>,
        state: CursorPageState<T>,
        apply: (CursorPageState<T>) -> Unit,
        keyOf: ((T) -> String)?,
        isCurrent: () -> Boolean = { true },
        onLoaded: (() -> Unit)? = null,
    ) {
        if (state.loading || state.loadingMore || state.endReached || state.nextCursor == null) return
        if (!isCurrent()) return
        viewModelScope.launch {
            if (!isCurrent()) return@launch
            apply(state.copy(loadingMore = true, error = null))
            when (val result = pager.more(state.nextCursor, state.generation)) {
                is CursorPager.LoadResult.Loaded -> if (isCurrent()) {
                    apply(
                        state.copy(
                            items = CursorPager.append(state.items, result.items, keyOf),
                            nextCursor = result.nextCursor,
                            endReached = result.endReached,
                            loadingMore = false,
                        ),
                    )
                    onLoaded?.invoke()
                }
                is CursorPager.LoadResult.Failed -> if (isCurrent()) apply(
                    state.copy(loadingMore = false, error = libraryError(result.error)),
                )
                else -> if (isCurrent()) apply(state.copy(loadingMore = false))
            }
        }
    }

    /**
     * Change the Release sort and restart that cursor chain.
     *
     * The server binds its cursor to the sort/direction pair, and older servers
     * silently ignore the additive parameters. The control is only offered on a
     * server version that publishes them, and the current page is replaced rather
     * than mixed with results from another ordering.
     */
    fun setAlbumSort(sort: AlbumSort) {
        val state = mutableLibrary.value
        if (state.albumSort == sort || !state.serverInfo.supportsCatalogSort) return
        val generation = System.nanoTime()
        albumSortJob?.cancel()
        albumPager.begin(generation)
        mutableLibrary.value = state.copy(
            albumSort = sort,
            albums = CursorPageState(loading = true, generation = generation),
        )
        albumSortJob = viewModelScope.launch {
            firstPage(albumPager) {
                mutableLibrary.value = mutableLibrary.value.copy(albums = it)
            }
        }
    }

    fun setArtistSort(sort: ArtistSort) {
        val state = mutableLibrary.value
        if (state.artistSort == sort || !state.serverInfo.supportsCatalogSort) return
        val generation = System.nanoTime()
        artistSortJob?.cancel()
        artistPager.begin(generation)
        mutableLibrary.value = state.copy(
            artistSort = sort,
            artists = CursorPageState(loading = true, generation = generation),
        )
        artistSortJob = viewModelScope.launch {
            firstPage(artistPager) {
                mutableLibrary.value = mutableLibrary.value.copy(artists = it)
            }
        }
    }

    fun loadMoreAlbums() {
        val state = mutableLibrary.value.albums
        more(albumPager, state, {
            mutableLibrary.value = mutableLibrary.value.copy(albums = it)
        }, Album::id, isCurrent = { albumPager.isCurrent(state.generation) })
    }

    fun loadMoreArtists() {
        val state = mutableLibrary.value.artists
        more(artistPager, state, {
            mutableLibrary.value = mutableLibrary.value.copy(artists = it)
        }, Artist::id, isCurrent = { artistPager.isCurrent(state.generation) })
    }

    fun loadMorePlaylists() {
        val generation = mutableLibrary.value.playlists.generation
        if (!playlistRefreshes.isCurrent(generation)) return
        more(playlistPager, mutableLibrary.value.playlists, {
            mutableLibrary.value = mutableLibrary.value.copy(playlists = it)
        }, Playlist::id, isCurrent = { playlistRefreshes.isCurrent(generation) })
    }

    fun loadMoreTracks() = more(trackPager, mutableLibrary.value.tracks, {
        mutableLibrary.value = mutableLibrary.value.copy(tracks = it)
    }, Track::id)

    fun loadMoreFavorites() = more(favoritePager, mutableLibrary.value.favorites, {
        mutableLibrary.value = mutableLibrary.value.copy(favorites = it)
    }, Track::id)

    fun loadMoreFavoriteArtists() = more(favoriteArtistPager, mutableLibrary.value.favoriteArtists, {
        mutableLibrary.value = mutableLibrary.value.copy(favoriteArtists = it)
    }, Artist::id)

    fun loadMoreArtistReleases() = more(artistReleasePager, mutableLibrary.value.artistReleases, {
        mutableLibrary.value = mutableLibrary.value.copy(artistReleases = it)
    }, Album::id)

    private fun update(rebuildQueue: Boolean = true) {
        val player = controller ?: return
        if (!rebuildQueue) {
            mutableState.value = mutableState.value.withPlaybackProgress(
                isPlaying = player.isPlaying,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
                positionMs = player.currentPosition.coerceAtLeast(0),
                durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
                    ?: mutableState.value.current?.durationMs ?: 0,
            )
            return
        }
        val catalog = activeCatalog
        val library = mutableLibrary.value
        fun withListenerState(track: Track): Track = track.copy(
            rating = trackRatingOverrides[track.id] ?: track.rating,
            favorite = library.trackFavoriteOverrides[track.id] ?: track.favorite,
            disliked = library.trackDislikeOverrides[track.id] ?: track.disliked,
            pinned = pinnedOverrides[track.id] ?: track.pinned,
        )
        val current = player.currentMediaItem?.let(catalog::trackFromMediaItem)?.let(::withListenerState)
        val queue = (0 until player.mediaItemCount).mapNotNull { index ->
            catalog.trackFromMediaItem(player.getMediaItemAt(index))?.let(::withListenerState)
        }
        current?.let { ensureListenerState(it.id) }
        // Use a HashSet: a list membership check makes a 1,200-item order walk O(N²).
        val order = mutableListOf<Int>()
        val visited = HashSet<Int>()
        val timeline = player.currentTimeline
        var index = timeline.getFirstWindowIndex(player.shuffleModeEnabled)
        while (index != C.INDEX_UNSET && visited.add(index) && order.size < player.mediaItemCount) {
            order += index
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
        }
        mutableState.value = mutableState.value.copy(
            connected = true,
            current = current,
            queue = queue,
            queueOrder = order,
            currentIndex = player.currentMediaItemIndex.coerceAtLeast(0),
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            positionMs = player.currentPosition.coerceAtLeast(0),
            durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: current?.durationMs ?: 0,
            shuffle = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
        )
    }

    fun play(
        tracks: List<Track>,
        index: Int = 0,
        context: QueueContext = QueueContext.MANUAL,
        contextId: String? = null,
        mix: ShuffleMixState? = null,
    ) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            val safeIndex = index.coerceIn(tracks.indices)
            val start = tracks[safeIndex]
            val resolvedStart = if (
                start.artist.isBlank() || start.albumTitle.isBlank() ||
                start.releaseYear == 0 || start.artwork is Artwork.Local
            ) {
                runCatching { activeCatalog.resolveTrackContext(start) }.getOrDefault(start)
            } else {
                start
            }
            val playable = tracks.toMutableList().also { it[safeIndex] = resolvedStart }
            if (resolvedStart.id == mutableState.value.current?.id) {
                mutableState.value = mutableState.value.copy(current = resolvedStart)
            }
            val items = activeCatalog.mediaItemsFor(playable)
                .map { LiveMediaItems.withQueueContext(it, context, contextId) }
                .map { item -> mix?.let { LiveMediaItems.withShuffleMix(item, it) } ?: item }
            if (items.isEmpty()) {
                mutableState.value = mutableState.value.copy(error = "That music is no longer available.")
                return@launch
            }
            controller?.apply {
                if (mix != null) shuffleModeEnabled = false
                setMediaItems(items, index.coerceIn(items.indices), 0)
                prepare()
                play()
            }
            clearError()
        }
    }

    fun playAlbum(id: String, index: Int = 0) = viewModelScope.launch {
        val tracks = runCatching { activeCatalog.albumTracks(id) }.getOrElse { emptyList() }
        if (tracks.isNotEmpty()) play(tracks, index, QueueContext.ALBUM, id)
    }

    fun playPlaylist(id: String) = viewModelScope.launch {
        // A dynamic playlist is evaluated once when it opens. Reuse that exact
        // evaluation for "Play playlist" so a random-ordered list cannot silently
        // change between the visible detail and the started queue.
        val loaded = mutableLibrary.value
        val tracks = loaded.playlistTracksForPlayback(id)
            ?: runCatching { activeCatalog.playlistTracks(id) }.getOrElse { emptyList() }
        if (tracks.isNotEmpty()) play(tracks, 0, QueueContext.PLAYLIST, id)
    }

    /**
     * Starts a fresh server-random mix.
     *
     * The endpoint is additive in contract 1.6.0. An empty selection, a 404 and a
     * transient failure all surface as a short message instead of an empty queue.
     */
    fun playRandomTracks() = viewModelScope.launch {
        val tracks = try {
            activeCatalog.randomTracks()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val message = if (
                error is org.melodee.android.live.api.ApiException && error.statusCode == 404
            ) {
                "Shuffle mix isn't available on this server yet."
            } else {
                libraryError(error)
            }
            mutableState.value = mutableState.value.copy(error = message)
            return@launch
        }
        if (tracks.isEmpty()) {
            mutableState.value = mutableState.value.copy(
                error = "No songs are available for a shuffle mix yet.",
            )
            return@launch
        }
        play(tracks, 0, QueueContext.RADIO, "random")
    }

    fun setShuffleMix(mix: org.melodee.android.model.ShuffleMix) {
        viewModelScope.launch { app.preferences.shuffleMix(mix) }
    }

    /**
     * Start the configured Home mix.
     *
     * Everything and community mixes rely on the server's eligible-random query;
     * personal favorites and ratings use the existing list/MQL read surfaces so the
     * feature works before a server adds the extended random filters. Every result
     * is filtered against the account's dislike index as a final guard.
     */
    fun playShuffleMix(
        mix: org.melodee.android.model.ShuffleMix = settings.value.shuffleMix,
    ) {
        shuffleMixJob?.cancel()
        shuffleMixJob = viewModelScope.launch {
            val source = mix.source
            val initial = mutableLibrary.value.serverInfo
            val confirmed = if (initial.fetchedAtMillis == 0L) {
                container.confirmServerInfo()
            } else {
                initial
            }
            val server = confirmed ?: org.melodee.android.live.auth.ServerInfo()
            if (source == ShuffleSource.COMMUNITY_RATED &&
                (!server.mixFilters || !server.communityRatings)
            ) {
                mutableState.value = mutableState.value.copy(
                    error = "Community-rated mixes aren't available on this server yet.",
                )
                return@launch
            }
            // A missing capability is not a confirmed "false" flag. Favorites always
            // continue: seeded when confirmed, favorite-random on mix-filter servers,
            // otherwise the canonical favorites cursor.
            val mode = shuffleMixModeFor(
                source = source,
                capabilitiesConfirmed = confirmed != null,
                seededRandomPaging = server.seededRandomPaging,
                mixFilters = server.mixFilters,
            )
            val listenerIndex = mutableLibrary.value.listenerIndex
            val loader = ShuffleMixPageLoader(activeCatalog)
            var continuation: ShuffleMixState? = null
            val tracks = try {
                if (mode != ShuffleMixMode.NONE) {
                    val seed = if (mode == ShuffleMixMode.SEEDED_CURSOR) {
                        java.util.UUID.randomUUID().toString()
                    } else {
                        ""
                    }
                    var batch = loader.initial(mode, mix, seed, listenerIndex)
                    var emptyPages = if (batch.items.isEmpty()) 1 else 0
                    while (batch.items.isEmpty() && batch.state.canContinue) {
                        val canKeep = when (mode) {
                            ShuffleMixMode.RANDOM_FAVORITES ->
                                ShuffleMixPolicy.shouldContinueAfterEmptyRandomBatch(emptyPages)
                            else -> ShuffleMixPolicy.shouldContinueAfterEmptyCursorPage(
                                emptyPages, batch.state.nextCursor,
                            )
                        }
                        if (!canKeep) {
                            batch = batch.copy(state = batch.state.copy(exhausted = true))
                            break
                        }
                        batch = loader.next(batch.state, emptySet(), listenerIndex)
                        emptyPages++
                    }
                    continuation = batch.state.takeIf {
                        it.mode != ShuffleMixMode.NONE && it.canContinue
                    }
                    batch.items
                } else {
                    when (source) {
                        ShuffleSource.EVERYTHING ->
                            activeCatalog.randomTracks(
                                limit = 50,
                                excludeDisliked = true,
                                // Older servers ignore only the track flag; the client
                                // filter below still removes known disliked contexts.
                                excludeDislikedReleases = server.mixFilters,
                                excludeDislikedArtists = server.mixFilters,
                            )
                        ShuffleSource.FAVORITES ->
                            activeCatalog.favorites(null, 100).items
                        ShuffleSource.MY_RATED ->
                            activeCatalog.mqlTracks("preference.rating >= ${mix.minRating}", 100)
                        ShuffleSource.COMMUNITY_RATED ->
                            activeCatalog.randomTracks(
                                limit = 50,
                                minRating = mix.minRating,
                                ratingSource = "community",
                                minCommunityRatingCount = 1,
                                excludeDisliked = true,
                                excludeDislikedReleases = true,
                                excludeDislikedArtists = true,
                            )
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.value = mutableState.value.copy(
                    error = when (source) {
                        ShuffleSource.COMMUNITY_RATED ->
                            "Community-rated mixes aren't available on this server yet."
                        ShuffleSource.MY_RATED ->
                            "Rated mixes aren't available on this server yet."
                        else -> libraryError(error)
                    },
                )
                return@launch
            }
            val index = mutableLibrary.value.listenerIndex
            val eligible = tracks
                .distinctBy(Track::id)
                .filterNot { index.disallows(it) }
                .let { if (mode == ShuffleMixMode.NONE) it.shuffled() else it }
            if (eligible.isEmpty()) {
                mutableState.value = mutableState.value.copy(
                    error = "No songs match this shuffle mix yet.",
                )
                return@launch
            }
            play(eligible, 0, QueueContext.RADIO, "shuffle", continuation)
        }
    }

    fun togglePlay() {
        controller?.let { player ->
            if (player.isPlaying) player.pause()
            else {
                if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
    }

    fun next() { controller?.seekToNextMediaItem() }
    fun previous() { controller?.seekToPrevious() }
    fun seek(positionMs: Long) { controller?.seekTo(positionMs.coerceAtLeast(0)) }
    fun selectQueue(index: Int) { controller?.apply { seekTo(index, 0); play() } }
    fun removeQueue(index: Int) { controller?.removeMediaItem(index) }
    fun moveUp(index: Int) { if (index > 0) controller?.moveMediaItem(index, index - 1) }
    fun shuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    fun repeat() { controller?.let { it.repeatMode = (it.repeatMode + 1) % 3 } }

    private fun loadedTrack(trackId: String): Track? =
        sequenceOf(
            mutableLibrary.value.selectedAlbumTracks,
            mutableLibrary.value.selectedPlaylistTracks,
            mutableLibrary.value.tracks.items,
            mutableLibrary.value.home.recentTracks,
            mutableLibrary.value.search.tracks,
            mutableLibrary.value.favorites.items,
            mutableState.value.queue,
        ).flatten().firstOrNull { it.id == trackId }
            ?: mutableState.value.current?.takeIf { it.id == trackId }

    fun favorite(trackId: String) {
        val listenerToken = listenerGeneration.snapshot()
        viewModelScope.launch {
            val loaded = mutableLibrary.value
            val knownTrack = loadedTrack(trackId)
            // Match the row display semantics: any loaded source saying favorite wins,
            // and a successful session toggle outranks them all. Reading only the
            // favorites page mis-read tracks opened from another list.
            val liked = loaded.trackFavoriteOverrides[trackId]
                ?: (
                    loaded.favorites.items.firstOrNull { it.id == trackId }?.favorite == true ||
                        loaded.listenerIndex.trackFavorite(trackId) ||
                        knownTrack?.favorite == true
                    )
            val target = !liked
            runCatching { activeCatalog.setFavorite(trackId, target) }
                .onSuccess {
                    if (!listenerGeneration.isAccountCurrent(listenerToken)) return@onSuccess
                    // Queue metadata is a snapshot; keep the toggle authoritative and
                    // update every already-loaded view without refetching the library.
                    if (knownTrack != null) {
                        mutableLibrary.value = mutableLibrary.value.withTrackFavorite(knownTrack, target)
                    }
                    container.noteListenerStateChanged()
                    update()
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    /** Load the server's favourite/rating once per track, outside the 250 ms UI tick. */
    private fun ensureListenerState(trackId: String) {
        if (!listenerStateLoaded.add(trackId)) return
        val listenerToken = listenerGeneration.snapshot()
        viewModelScope.launch {
            val state = runCatching { activeCatalog.listenerState(trackId) }.getOrNull()
            if (!listenerGeneration.isCurrent(listenerToken)) return@launch
            if (state != null) {
                var library = mutableLibrary.value
                if (!library.trackFavoriteOverrides.containsKey(trackId)) {
                    library = library.copy(
                        trackFavoriteOverrides = library.trackFavoriteOverrides +
                            (trackId to state.favorite),
                    )
                }
                if (!trackRatingOverrides.containsKey(trackId)) {
                    trackRatingOverrides[trackId] = state.rating
                }
                if (!library.trackDislikeOverrides.containsKey(trackId)) {
                    library = library.copy(
                        trackDislikeOverrides = library.trackDislikeOverrides +
                            (trackId to state.disliked),
                    )
                }
                if (!pinnedOverrides.containsKey(trackId)) {
                    pinnedOverrides[trackId] = state.pinned
                }
                if (library != mutableLibrary.value) mutableLibrary.value = library
                update()
            } else {
                kotlinx.coroutines.delay(5_000)
                if (listenerGeneration.isCurrent(listenerToken)) {
                    listenerStateLoaded.remove(trackId)
                }
            }
        }
    }

    /**
     * Resolve missing display context for one summary track.
     *
     * Duplicate requests are dropped and at most four details are in flight. The
     * result is merged into the library state and into the authoritative player
     * track when it is the current one, so the player cover updates in place.
     */
    fun requestTrackContext(track: Track) {
        if (!mutableLibrary.value.signedIn) return
        if (track.artist.isNotBlank() && track.albumTitle.isNotBlank() && track.releaseYear > 0 &&
            track.artwork !is org.melodee.android.model.Artwork.Local
        ) {
            return
        }
        if (!contextRequests.add(track.id)) return
        viewModelScope.launch {
            contextSemaphore.withPermit {
                val enriched = runCatching { activeCatalog.resolveTrackContext(track) }.getOrNull()
                if (enriched == null) {
                    contextRequests.remove(track.id)
                    return@withPermit
                }
                val current = mutableLibrary.value.trackContexts
                mutableLibrary.value = mutableLibrary.value.copy(
                    trackContexts = (current + (track.id to enriched))
                        .let { if (it.size > TRACK_CONTEXT_LIMIT) it - it.keys.first() else it },
                )
                if (mutableState.value.current?.id == track.id) {
                    mutableState.value = mutableState.value.copy(current = enriched)
                    update()
                }
            }
        }
    }

    fun favoriteArtist(artistId: String) {
        val artist = mutableLibrary.value.selectedArtist?.takeIf { it.id == artistId } ?: return
        viewModelScope.launch {
            val target = !artist.favorite
            runCatching { activeCatalog.setArtistFavorite(artistId, target) }
                .onSuccess {
                    val favoriteArtists = mutableLibrary.value.favoriteArtists
                    val items = if (target) {
                        listOf(artist.copy(favorite = true)) +
                            favoriteArtists.items.filter { it.id != artistId }
                    } else {
                        favoriteArtists.items.filter { it.id != artistId }
                    }
                    mutableLibrary.value = mutableLibrary.value
                        .withArtistFavorite(artistId, target)
                        .copy(
                            selectedArtist = mutableLibrary.value.selectedArtist
                                ?.takeIf { it.id == artistId }?.copy(favorite = target),
                            favoriteArtists = favoriteArtists.copy(items = items),
                        )
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun rateArtist(artistId: String, rating: Int) {
        if (rating !in 0..5) return
        viewModelScope.launch {
            runCatching { activeCatalog.setArtistRating(artistId, rating) }
                .onSuccess {
                    mutableLibrary.value = mutableLibrary.value.copy(
                        selectedArtist = mutableLibrary.value.selectedArtist
                            ?.takeIf { it.id == artistId }?.copy(rating = rating),
                    )
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun dislikeArtist(artistId: String) {
        val artist = mutableLibrary.value.selectedArtist?.takeIf { it.id == artistId } ?: return
        viewModelScope.launch {
            val target = !artist.disliked
            runCatching { activeCatalog.setArtistDislike(artistId, target) }
                .onSuccess {
                    mutableLibrary.value = mutableLibrary.value
                        .withArtistDislike(artistId, target)
                        .copy(
                            selectedArtist = mutableLibrary.value.selectedArtist
                                ?.takeIf { it.id == artistId }?.copy(disliked = target),
                        )
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun pinArtist(artistId: String) {
        val artist = mutableLibrary.value.selectedArtist?.takeIf { it.id == artistId } ?: return
        viewModelScope.launch {
            val target = !artist.pinned
            runCatching { activeCatalog.setArtistPin(artistId, target) }
                .onSuccess {
                    mutableLibrary.value = mutableLibrary.value.copy(
                        selectedArtist = mutableLibrary.value.selectedArtist
                            ?.takeIf { it.id == artistId }?.copy(pinned = target),
                    )
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun favoriteAlbum(albumId: String) {
        val album = mutableLibrary.value.selectedAlbum?.takeIf { it.id == albumId } ?: return
        viewModelScope.launch {
            val target = !album.favorite
            runCatching { activeCatalog.setReleaseFavorite(albumId, target) }
                .onSuccess {
                    mutableLibrary.value = mutableLibrary.value
                        .withReleaseFavorite(albumId, target)
                        .copy(
                            selectedAlbum = mutableLibrary.value.selectedAlbum
                                ?.takeIf { it.id == albumId }?.copy(favorite = target),
                        )
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun dislikeAlbum(albumId: String) {
        val album = mutableLibrary.value.selectedAlbum?.takeIf { it.id == albumId } ?: return
        viewModelScope.launch {
            val target = !album.disliked
            runCatching { activeCatalog.setReleaseDislike(albumId, target) }
                .onSuccess {
                    mutableLibrary.value = mutableLibrary.value
                        .withReleaseDislike(albumId, target)
                        .copy(
                            selectedAlbum = mutableLibrary.value.selectedAlbum
                                ?.takeIf { it.id == albumId }?.copy(disliked = target),
                        )
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun pinAlbum(albumId: String) {
        val album = mutableLibrary.value.selectedAlbum?.takeIf { it.id == albumId } ?: return
        viewModelScope.launch {
            val target = !album.pinned
            runCatching { activeCatalog.setReleasePin(albumId, target) }
                .onSuccess {
                    val pinned = if (target) {
                        listOf(album.copy(pinned = true)) +
                            mutableLibrary.value.pinnedAlbums.filter { it.id != albumId }
                    } else {
                        mutableLibrary.value.pinnedAlbums.filter { it.id != albumId }
                    }
                    mutableLibrary.value = mutableLibrary.value
                        .withReleasePin(albumId, target)
                        .copy(
                            pinnedAlbums = pinned,
                            selectedAlbum = mutableLibrary.value.selectedAlbum
                                ?.takeIf { it.id == albumId }?.copy(pinned = target),
                        )
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun dislikeTrack(trackId: String) {
        val track = loadedTrack(trackId) ?: return
        val listenerToken = listenerGeneration.snapshot()
        viewModelScope.launch {
            val disliked = mutableLibrary.value.trackDislikeOverrides[trackId]
                ?: (track.disliked || mutableLibrary.value.listenerIndex.trackDisliked(trackId))
            val target = !disliked
            runCatching { activeCatalog.setTrackDislike(trackId, target) }
                .onSuccess {
                    if (!listenerGeneration.isAccountCurrent(listenerToken)) return@onSuccess
                    mutableLibrary.value = mutableLibrary.value.withTrackDislike(track, target)
                    container.noteListenerStateChanged()
                    update()
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun pinTrack(trackId: String) {
        val track = mutableState.value.current?.takeIf { it.id == trackId } ?: return
        val listenerToken = listenerGeneration.snapshot()
        viewModelScope.launch {
            val target = !track.pinned
            runCatching { activeCatalog.setTrackPin(trackId, target) }
                .onSuccess {
                    if (!listenerGeneration.isAccountCurrent(listenerToken)) return@onSuccess
                    pinnedOverrides[trackId] = target
                    container.noteListenerStateChanged()
                    update()
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun rateAlbum(albumId: String, rating: Int) {
        if (rating !in 0..5) return
        viewModelScope.launch {
            runCatching { activeCatalog.setReleaseRating(albumId, rating) }
                .onSuccess {
                    mutableLibrary.value = mutableLibrary.value.copy(
                        selectedAlbum = mutableLibrary.value.selectedAlbum
                            ?.takeIf { it.id == albumId }?.copy(rating = rating),
                    )
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun rateTrack(trackId: String, rating: Int) {
        if (rating !in 0..5) return
        val listenerToken = listenerGeneration.snapshot()
        viewModelScope.launch {
            runCatching { activeCatalog.setTrackRating(trackId, rating) }
                .onSuccess {
                    if (!listenerGeneration.isAccountCurrent(listenerToken)) return@onSuccess
                    trackRatingOverrides[trackId] = rating
                    mutableLibrary.value = mutableLibrary.value.withTrackRating(trackId, rating)
                    container.noteListenerStateChanged()
                    update()
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun rememberPosition(value: Boolean) { viewModelScope.launch { app.preferences.rememberPosition(value) } }
    fun pauseOnDisconnect(value: Boolean) { viewModelScope.launch { app.preferences.pauseOnDisconnect(value) } }
    fun clearQueue() {
        controller?.apply { stop(); clearMediaItems() }
        viewModelScope.launch {
            app.database.playbackDao().clear()
            val account = container.session.currentAccount()
            if (account != null) {
                container.queueStore.clear(org.melodee.core.auth.AccountScope(account.serverId, account.accountId))
            }
        }
    }

    fun clearError() { mutableState.value = mutableState.value.copy(error = null) }

    fun refresh() = reloadLibrary()

    suspend fun lastServerAddress(): String? = container.session.lastServer()

    /**
     * Starts device-authorization sign-in. [onPrompt] receives the code and the
     * server's approval URL so the UI can open a Custom Tab; [onResult] is called
     * exactly once with the final outcome.
     */
    fun beginSignIn(
        origin: String,
        onPrompt: (DeviceLoginPrompt) -> Unit,
        onResult: (LiveLoginResult) -> Unit,
    ) {
        signInJob?.cancel()
        signInCancelled.set(false)
        signInJob = viewModelScope.launch {
            val result = runCatching {
                container.session.signIn(
                    rawOrigin = origin,
                    isCancelled = { signInCancelled.get() },
                    onPrompt = onPrompt,
                )
            }.getOrElse { error ->
                LiveLoginResult.Failure(error.message ?: "Sign-in failed")
            }
            onResult(result)
        }
    }

    fun cancelSignIn() {
        signInCancelled.set(true)
        signInJob?.cancel()
        signInJob = null
    }

    fun signOut() {
        signInCancelled.set(true)
        viewModelScope.launch { container.session.logout() }
    }

    /**
     * Debounced grouped search.
     *
     * The field updates immediately, but the previous result page stays visible
     * while the 400 ms debounce runs. Only the actual network wait is reported as
     * [LibraryUiState.searchLoading]; [LibraryUiState.searchPending] covers both
     * the debounce and the request. A one-character query is never sent.
     */
    fun search(query: String) {
        searchJob?.cancel()
        val generation = ++searchGeneration
        val normalized = SearchPolicy.normalize(query)
        val searchable = SearchPolicy.isSearchable(normalized)

        // Trailing spaces or an unchanged query must not re-hit the server.
        if (searchable && normalized == lastSearchQuery &&
            mutableLibrary.value.searchError == null
        ) {
            mutableLibrary.value = mutableLibrary.value.copy(searchQuery = query)
            return
        }

        mutableLibrary.value = mutableLibrary.value.copy(
            searchQuery = query,
            searchPending = searchable,
            searchLoading = false,
            searchError = null,
            search = if (searchable) mutableLibrary.value.search else SearchResults(),
            hasMoreSearchTracks = false,
            hasMoreSearchReleases = false,
            hasMoreSearchArtists = false,
        )
        if (!searchable) {
            lastSearchQuery = ""
            return
        }
        searchJob = viewModelScope.launch {
            delay(SearchPolicy.DEBOUNCE_MS)
            if (generation != searchGeneration) return@launch
            mutableLibrary.value = mutableLibrary.value.copy(searchLoading = true)
            try {
                val results = activeCatalog.searchDomain(normalized, "all", PAGE_SIZE, null)
                if (generation != searchGeneration) return@launch
                lastSearchQuery = normalized
                mutableLibrary.value = mutableLibrary.value.copy(
                    search = results,
                    searchPending = false,
                    searchLoading = false,
                    searchError = null,
                    hasMoreSearchTracks = results.nextTrackCursor != null,
                    hasMoreSearchReleases = results.nextAlbumCursor != null,
                    hasMoreSearchArtists = results.nextArtistCursor != null,
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation != searchGeneration) return@launch
                mutableLibrary.value = mutableLibrary.value.copy(
                    search = SearchResults(),
                    searchPending = false,
                    searchLoading = false,
                    searchError = libraryError(error),
                )
            }
        }
    }

    fun loadMoreSearch() {
        val state = mutableLibrary.value
        if (state.searchLoading || state.searchPending) return
        val query = SearchPolicy.normalize(state.searchQuery)
        if (!SearchPolicy.isSearchable(query)) return
        val generation = searchGeneration
        viewModelScope.launch {
            try {
                var merged = state.search
                if (state.hasMoreSearchTracks) {
                    val next = activeCatalog.searchDomain(query, "tracks", PAGE_SIZE, merged.nextTrackCursor)
                    merged = merged.copy(
                        tracks = (merged.tracks + next.tracks).distinctBy(Track::id),
                        nextTrackCursor = next.nextTrackCursor,
                    )
                }
                if (state.hasMoreSearchReleases) {
                    val next = activeCatalog.searchDomain(query, "releases", PAGE_SIZE, merged.nextAlbumCursor)
                    merged = merged.copy(
                        albums = (merged.albums + next.albums).distinctBy(Album::id),
                        nextAlbumCursor = next.nextAlbumCursor,
                    )
                }
                if (state.hasMoreSearchArtists) {
                    val next = activeCatalog.searchDomain(query, "artists", PAGE_SIZE, merged.nextArtistCursor)
                    merged = merged.copy(
                        artists = (merged.artists + next.artists).distinctBy(Artist::id),
                        nextArtistCursor = next.nextArtistCursor,
                    )
                }
                if (generation != searchGeneration) return@launch
                mutableLibrary.value = mutableLibrary.value.copy(
                    search = merged,
                    searchError = null,
                    hasMoreSearchTracks = merged.nextTrackCursor != null,
                    hasMoreSearchReleases = merged.nextAlbumCursor != null,
                    hasMoreSearchArtists = merged.nextArtistCursor != null,
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableLibrary.value = mutableLibrary.value.copy(searchError = libraryError(error))
            }
        }
    }

    fun openAlbum(id: String) {
        selectionJob?.cancel()
        selectionJob = viewModelScope.launch {
            mutableLibrary.value = mutableLibrary.value.copy(
                selectedAlbum = null, selectedPlaylist = null, selectedArtist = null,
                selectedArtistRelationships = emptyList(),
                selectedPlaylistTracks = emptyList(), selectedPlaylistHasMore = false,
                artistReleases = CursorPageState(),
                selectionLoading = true, selectionError = null,
            )
            try {
                val album = activeCatalog.album(id) ?: throw IllegalStateException("Album not found")
                val tracks = activeCatalog.albumTracks(id)
                mutableLibrary.value = mutableLibrary.value.copy(
                    // A release summary cached from a browse page may not know its
                    // membership count; the complete detail is authoritative.
                    selectedAlbum = album.copy(
                        trackCount = album.trackCount.takeIf { it > 0 } ?: tracks.size,
                        trackIds = tracks.map(Track::id),
                    ),
                    selectedAlbumTracks = tracks,
                    selectionLoading = false, selectionError = null,
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableLibrary.value = mutableLibrary.value.copy(
                    selectionLoading = false, selectionError = libraryError(error),
                )
            }
        }
    }

    fun openPlaylist(id: String) {
        selectionJob?.cancel()
        selectionJob = viewModelScope.launch {
            mutableLibrary.value = mutableLibrary.value.copy(
                selectedAlbum = null, selectedPlaylist = null, selectedArtist = null,
                selectedArtistRelationships = emptyList(),
                selectedPlaylistTracks = emptyList(), selectedPlaylistHasMore = false,
                artistReleases = CursorPageState(),
                selectionLoading = true, selectionError = null,
            )
            try {
                val playlist = activeCatalog.playlist(id) ?: throw IllegalStateException("Playlist not found")
                val page = activeCatalog.playlistTracksPage(id)
                val tracks = page.tracks
                mutableLibrary.value = mutableLibrary.value.copy(
                    selectedPlaylist = playlist.copy(trackIds = tracks.map(Track::id)),
                    selectedPlaylistTracks = tracks,
                    selectedPlaylistHasMore = page.hasMore,
                    selectionLoading = false, selectionError = null,
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableLibrary.value = mutableLibrary.value.copy(
                    selectionLoading = false, selectionError = libraryError(error),
                )
            }
        }
    }

    /** Opens one artist and fills the related-artists section when the server supports it. */
    fun selectArtist(id: String) {
        selectionJob?.cancel()
        selectionJob = viewModelScope.launch {
            mutableLibrary.value = mutableLibrary.value.copy(
                selectedAlbum = null, selectedPlaylist = null, selectedArtist = null,
                selectedArtistRelationships = emptyList(),
                selectedPlaylistTracks = emptyList(), selectedPlaylistHasMore = false,
                artistReleases = CursorPageState(),
                selectionLoading = true, selectionError = null,
            )
            try {
                val artist = activeCatalog.artist(id) ?: throw IllegalStateException("Artist not found")
                mutableLibrary.value = mutableLibrary.value.copy(
                    selectedArtist = artist, selectionLoading = false, selectionError = null,
                )
                val generation = System.nanoTime()
                artistReleasePager.begin(generation)
                firstPage(artistReleasePager) {
                    mutableLibrary.value = mutableLibrary.value.copy(artistReleases = it)
                }
                val relationships = try {
                    activeCatalog.artistRelationships(id)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Relationships are additive. A pre-1.6.0 server, a transient
                    // failure or an empty result must not hide the artist itself.
                    emptyList()
                }
                if (mutableLibrary.value.selectedArtist?.id == id) {
                    mutableLibrary.value = mutableLibrary.value.copy(
                        selectedArtistRelationships = relationships,
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableLibrary.value = mutableLibrary.value.copy(
                    selectionLoading = false, selectionError = libraryError(error),
                )
            }
        }
    }

    /** Kept for existing browse call sites; [selectArtist] is the authoritative path. */
    fun openArtist(id: String) = selectArtist(id)

    private fun libraryError(error: Throwable): String = when (error) {
        is org.melodee.android.live.auth.NotSignedInException ->
            "Sign in to your Melodee server to browse your library."
        is org.melodee.android.live.auth.ReauthenticationRequiredException ->
            "Your sign-in expired. Sign in again."
        is org.melodee.android.live.auth.SessionOutcomeUnknownException ->
            "Sign-in could not be confirmed. Sign in again to recover."
        is org.melodee.android.live.api.ForbiddenApiException ->
            "This Melodee account is not allowed to do that."
        is org.melodee.android.live.api.UnauthorizedApiException ->
            "Your sign-in is no longer valid. Sign in again."
        is java.io.IOException -> "Could not reach the Melodee server."
        else -> "The Melodee catalog could not be retrieved."
    }

    private fun friendlyPlaybackError(error: PlaybackException): String =
        when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                "Connection lost. Cached music can keep playing; retry when the network returns."
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                "The server rejected this stream. Retry to resolve a fresh one."
            else -> "Playback stopped. Try playing this song again."
        }

    override fun onCleared() {
        controller?.removeListener(listener)
        MediaController.releaseFuture(controllerFuture)
    }
}
