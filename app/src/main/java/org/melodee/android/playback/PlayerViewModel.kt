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
import org.melodee.android.MelodeeApplication
import org.melodee.android.catalog.LiveMediaItems
import org.melodee.android.catalog.MusicCatalog
import org.melodee.android.data.UserSettings
import org.melodee.android.live.auth.DeviceLoginPrompt
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.model.Album
import org.melodee.android.model.Artist
import org.melodee.android.model.ArtistRelationship
import org.melodee.android.model.HomeFeed
import org.melodee.android.model.Page
import org.melodee.android.model.Playlist
import org.melodee.android.model.QueueContext
import org.melodee.android.model.SearchResults
import org.melodee.android.model.StatsSnapshot
import org.melodee.android.model.Track
import org.melodee.core.auth.AuthenticationState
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

data class LibraryUiState(
    val loading: Boolean = true,
    val authChecked: Boolean = false,
    val signedIn: Boolean = false,
    val accountName: String? = null,
    val home: HomeFeed = HomeFeed(),
    val stats: StatsSnapshot? = null,
    val statsLoading: Boolean = false,
    val statsError: String? = null,
    val albums: CursorPageState<Album> = CursorPageState(),
    val artists: CursorPageState<Artist> = CursorPageState(),
    val playlists: CursorPageState<Playlist> = CursorPageState(),
    val tracks: CursorPageState<Track> = CursorPageState(),
    val favorites: CursorPageState<Track> = CursorPageState(),
    val favoriteArtists: CursorPageState<Artist> = CursorPageState(),
    val selectedAlbum: Album? = null,
    val selectedPlaylist: Playlist? = null,
    val selectedArtist: Artist? = null,
    val selectedArtistRelationships: List<ArtistRelationship> = emptyList(),
    val selectedAlbumTracks: List<Track> = emptyList(),
    val selectedPlaylistTracks: List<Track> = emptyList(),
    val artistReleases: CursorPageState<Album> = CursorPageState(),
    val selectionLoading: Boolean = false,
    val selectionError: String? = null,
    val search: SearchResults = SearchResults(),
    val searchQuery: String = "",
    val searchLoading: Boolean = false,
    val searchError: String? = null,
    val hasMoreSearchTracks: Boolean = false,
    val hasMoreSearchReleases: Boolean = false,
    val hasMoreSearchArtists: Boolean = false,
    val credentialKind: String = "DEVICE",
    val credentialExpiresAtMillis: Long = 0,
    val credentialScopes: Set<String> = emptySet(),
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
    )
}

private const val PAGE_SIZE = 25
private const val SEARCH_DEBOUNCE_MS = 300L

class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MelodeeApplication
    private val container = app.container
    private var activeCatalog: MusicCatalog = container.liveCatalog
    private val trackRatingOverrides = mutableMapOf<String, Int>()
    private val favoriteOverrides = mutableMapOf<String, Boolean>()
    private val dislikedOverrides = mutableMapOf<String, Boolean>()
    private val pinnedOverrides = mutableMapOf<String, Boolean>()
    private val listenerStateLoaded = mutableSetOf<String>()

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
    private val signInCancelled = AtomicBoolean(false)
    private var searchGeneration = 0L
    private var statsGeneration = 0L
    private val playlistRefreshes = PlaylistRefreshGeneration()

    private val albumPager = CursorPager<Album> { cursor ->
        activeCatalog.albums(cursor, PAGE_SIZE).asCursorPage()
    }
    private val artistPager = CursorPager<Artist> { cursor ->
        activeCatalog.artists(cursor, PAGE_SIZE).asCursorPage()
    }
    private val playlistPager = CursorPager<Playlist> { cursor ->
        activeCatalog.playlists(cursor, PAGE_SIZE).asCursorPage()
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
        override fun onEvents(player: Player, events: Player.Events) { update() }
        override fun onPlayerError(error: PlaybackException) {
            mutableState.value = mutableState.value.copy(error = friendlyPlaybackError(error))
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
                trackRatingOverrides.clear()
                favoriteOverrides.clear()
                dislikedOverrides.clear()
                pinnedOverrides.clear()
                listenerStateLoaded.clear()
                reloadLibrary()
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
            while (isActive) { delay(250); update() }
        }
    }

    private fun <T> Page<T>.asCursorPage(): CursorPage<T> = CursorPage(items, nextCursor)

    private suspend fun currentArtistReleases(cursor: String?): Page<Album> {
        val artist = mutableLibrary.value.selectedArtist ?: return Page.empty()
        return activeCatalog.artistReleases(artist.id, cursor, PAGE_SIZE)
    }

    private fun reloadLibrary() {
        libraryJob?.cancel()
        statsJob?.cancel()
        playlistRefreshJob?.cancel()
        statsGeneration++
        val playlistGeneration = playlistRefreshes.next()
        playlistPager.begin(playlistGeneration)
        libraryJob = viewModelScope.launch {
            mutableLibrary.value = mutableLibrary.value.copy(
                loading = true, error = null, selectedAlbum = null, selectedPlaylist = null,
                selectedArtist = null, selectedArtistRelationships = emptyList(),
                selectedPlaylistTracks = emptyList(),
                selectionLoading = false, selectionError = null,
                stats = null, statsLoading = true, statsError = null,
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
                mutableLibrary.value = mutableLibrary.value.copy(
                    loading = false, authChecked = true, signedIn = true,
                    accountName = account.username, home = home,
                    albums = CursorPageState(), artists = CursorPageState(),
                    playlists = CursorPageState(), tracks = CursorPageState(),
                    favorites = CursorPageState(), favoriteArtists = CursorPageState(),
                    credentialKind = metadata.kind,
                    credentialExpiresAtMillis = metadata.expiresAtMillis,
                    credentialScopes = metadata.scopes,
                )
                refreshStats()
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
    fun refreshPlaylists() {
        if (!mutableLibrary.value.signedIn) return
        val generation = playlistRefreshes.next()
        playlistRefreshJob?.cancel()
        playlistPager.begin(generation)
        mutableLibrary.value = mutableLibrary.value.playlistRefreshStarted(generation)
        playlistRefreshJob = viewModelScope.launch { loadPlaylistsPage(generation) }
    }

    private suspend fun loadPlaylistsPage(generation: Long) {
        if (!playlistRefreshes.isCurrent(generation)) return
        mutableLibrary.value = mutableLibrary.value.playlistRefreshStarted(generation)
        try {
            // Fetch directly rather than through CursorPager.first(): the pager is
            // reset for the new generation so Show more starts from this page, but a
            // direct read keeps this path independent of any other pager load.
            val page = activeCatalog.playlists(null, PAGE_SIZE)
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
     * Refresh catalog, listening and portable user-state counters.
     *
     * Each request carries no-cache headers, so this is a fresh server read rather
     * than a cached envelope. The previous values stay visible if the refresh fails;
     * [LibraryUiState.statsError] marks them as not current.
     */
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
                ),
            )
            is CursorPager.LoadResult.Failed -> apply(
                CursorPageState(loading = false, error = libraryError(result.error)),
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
    ) {
        if (state.loading || state.loadingMore || state.endReached || state.nextCursor == null) return
        if (!isCurrent()) return
        viewModelScope.launch {
            if (!isCurrent()) return@launch
            apply(state.copy(loadingMore = true, error = null))
            when (val result = pager.more(state.nextCursor)) {
                is CursorPager.LoadResult.Loaded -> if (isCurrent()) apply(
                    state.copy(
                        items = CursorPager.append(state.items, result.items, keyOf),
                        nextCursor = result.nextCursor,
                        endReached = result.endReached,
                        loadingMore = false,
                    ),
                )
                is CursorPager.LoadResult.Failed -> if (isCurrent()) apply(
                    state.copy(loadingMore = false, error = libraryError(result.error)),
                )
                else -> if (isCurrent()) apply(state.copy(loadingMore = false))
            }
        }
    }

    fun loadMoreAlbums() = more(albumPager, mutableLibrary.value.albums, {
        mutableLibrary.value = mutableLibrary.value.copy(albums = it)
    }, Album::id)

    fun loadMoreArtists() = more(artistPager, mutableLibrary.value.artists, {
        mutableLibrary.value = mutableLibrary.value.copy(artists = it)
    }, Artist::id)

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

    private fun update() {
        val player = controller ?: return
        val catalog = activeCatalog
        fun withListenerState(track: Track): Track = track.copy(
            rating = trackRatingOverrides[track.id] ?: track.rating,
            favorite = favoriteOverrides[track.id] ?: track.favorite,
            disliked = dislikedOverrides[track.id] ?: track.disliked,
            pinned = pinnedOverrides[track.id] ?: track.pinned,
        )
        val current = player.currentMediaItem?.let(catalog::trackFromMediaItem)?.let(::withListenerState)
        val queue = (0 until player.mediaItemCount).mapNotNull { index ->
            catalog.trackFromMediaItem(player.getMediaItemAt(index))?.let(::withListenerState)
        }
        current?.let { ensureListenerState(it.id) }
        val order = mutableListOf<Int>()
        val timeline = player.currentTimeline
        var index = timeline.getFirstWindowIndex(player.shuffleModeEnabled)
        while (index != C.INDEX_UNSET && index !in order && order.size < player.mediaItemCount) {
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
    ) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            val items = activeCatalog.mediaItemsFor(tracks)
                .map { LiveMediaItems.withQueueContext(it, context, contextId) }
            if (items.isEmpty()) {
                mutableState.value = mutableState.value.copy(error = "That music is no longer available.")
                return@launch
            }
            controller?.apply {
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

    fun favorite(trackId: String) {
        viewModelScope.launch {
            val loaded = mutableLibrary.value
            val liked = favoriteOverrides[trackId]
                ?: loaded.favorites.items.firstOrNull { it.id == trackId }?.favorite
                ?: mutableState.value.current?.takeIf { it.id == trackId }?.favorite
                ?: false
            val target = !liked
            val knownTrack = sequenceOf(
                loaded.selectedAlbumTracks,
                loaded.selectedPlaylistTracks,
                loaded.tracks.items,
                loaded.home.recentTracks,
                loaded.search.tracks,
                loaded.favorites.items,
            ).flatten().firstOrNull { it.id == trackId }
                ?: mutableState.value.current?.takeIf { it.id == trackId }
            runCatching { activeCatalog.setFavorite(trackId, target) }
                .onSuccess {
                    // Queue metadata is a snapshot; keep the toggle authoritative and
                    // update every already-loaded view without refetching the library.
                    favoriteOverrides[trackId] = target
                    if (knownTrack != null) {
                        mutableLibrary.value = mutableLibrary.value.withTrackFavorite(knownTrack, target)
                    }
                    update()
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    /** Load the server's favourite/rating once per track, outside the 250 ms UI tick. */
    private fun ensureListenerState(trackId: String) {
        if (!listenerStateLoaded.add(trackId)) return
        viewModelScope.launch {
            val state = runCatching { activeCatalog.listenerState(trackId) }.getOrNull()
            if (state != null) {
                if (!favoriteOverrides.containsKey(trackId)) {
                    favoriteOverrides[trackId] = state.favorite
                }
                if (!trackRatingOverrides.containsKey(trackId)) {
                    trackRatingOverrides[trackId] = state.rating
                }
                if (!dislikedOverrides.containsKey(trackId)) {
                    dislikedOverrides[trackId] = state.disliked
                }
                if (!pinnedOverrides.containsKey(trackId)) {
                    pinnedOverrides[trackId] = state.pinned
                }
                update()
            } else {
                kotlinx.coroutines.delay(5_000)
                listenerStateLoaded.remove(trackId)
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
                    mutableLibrary.value = mutableLibrary.value.copy(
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
                    mutableLibrary.value = mutableLibrary.value.copy(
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
                    mutableLibrary.value = mutableLibrary.value.copy(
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
                    mutableLibrary.value = mutableLibrary.value.copy(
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
                    mutableLibrary.value = mutableLibrary.value.copy(
                        selectedAlbum = mutableLibrary.value.selectedAlbum
                            ?.takeIf { it.id == albumId }?.copy(pinned = target),
                    )
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun dislikeTrack(trackId: String) {
        val track = mutableState.value.current?.takeIf { it.id == trackId } ?: return
        viewModelScope.launch {
            val target = !track.disliked
            runCatching { activeCatalog.setTrackDislike(trackId, target) }
                .onSuccess {
                    dislikedOverrides[trackId] = target
                    update()
                }
                .onFailure { mutableState.value = mutableState.value.copy(error = libraryError(it)) }
        }
    }

    fun pinTrack(trackId: String) {
        val track = mutableState.value.current?.takeIf { it.id == trackId } ?: return
        viewModelScope.launch {
            val target = !track.pinned
            runCatching { activeCatalog.setTrackPin(trackId, target) }
                .onSuccess {
                    pinnedOverrides[trackId] = target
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
        viewModelScope.launch {
            runCatching { activeCatalog.setTrackRating(trackId, rating) }
                .onSuccess {
                    trackRatingOverrides[trackId] = rating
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

    fun search(query: String) {
        searchJob?.cancel()
        val generation = ++searchGeneration
        mutableLibrary.value = mutableLibrary.value.copy(
            searchQuery = query,
            searchLoading = query.isNotBlank(),
            searchError = null,
            search = if (query.isBlank()) SearchResults() else mutableLibrary.value.search,
            hasMoreSearchTracks = false,
            hasMoreSearchReleases = false,
            hasMoreSearchArtists = false,
        )
        if (query.isBlank()) return
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            try {
                val results = activeCatalog.searchDomain(query.trim(), "all", PAGE_SIZE, null)
                if (generation != searchGeneration) return@launch
                mutableLibrary.value = mutableLibrary.value.copy(
                    search = results,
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
                    search = SearchResults(), searchLoading = false,
                    searchError = libraryError(error),
                )
            }
        }
    }

    fun loadMoreSearch() {
        val state = mutableLibrary.value
        if (state.searchLoading) return
        val query = state.searchQuery.trim()
        if (query.isEmpty()) return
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
                selectedPlaylistTracks = emptyList(), artistReleases = CursorPageState(),
                selectionLoading = true, selectionError = null,
            )
            try {
                val album = activeCatalog.album(id) ?: throw IllegalStateException("Album not found")
                val tracks = activeCatalog.albumTracks(id)
                mutableLibrary.value = mutableLibrary.value.copy(
                    // A release summary cached from a browse page may not know its
                    // membership count; the complete detail is authoritative.
                    selectedAlbum = album.copy(
                        trackCount = tracks.size,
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
                selectedPlaylistTracks = emptyList(), artistReleases = CursorPageState(),
                selectionLoading = true, selectionError = null,
            )
            try {
                val playlist = activeCatalog.playlist(id) ?: throw IllegalStateException("Playlist not found")
                val tracks = activeCatalog.playlistTracks(id)
                mutableLibrary.value = mutableLibrary.value.copy(
                    selectedPlaylist = playlist.copy(trackIds = tracks.map(Track::id)),
                    selectedPlaylistTracks = tracks,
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
                selectedPlaylistTracks = emptyList(), artistReleases = CursorPageState(),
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
        super.onCleared()
    }
}
