package org.melodee.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import org.melodee.android.live.auth.supportsCatalogSort
import org.melodee.android.model.Album
import org.melodee.android.model.AlbumSort
import org.melodee.android.model.ArtistSort
import org.melodee.android.model.albumRuntimeLabel
import org.melodee.android.model.CatalogStats
import org.melodee.android.model.ListeningStats
import org.melodee.android.model.Playlist
import org.melodee.android.model.Track
import org.melodee.android.model.UserStateSummary
import org.melodee.android.model.SearchPolicy
import org.melodee.android.model.homePlaylists
import org.melodee.android.model.isDynamicPlaylist
import org.melodee.android.model.playlistSubtitle
import org.melodee.android.playback.LibraryUiState
import org.melodee.android.playback.PlaybackUiState
import org.melodee.android.playback.PlayerViewModel
import org.melodee.core.paging.CursorPageState

private fun <T> CursorPageState<T>.hasMore(): Boolean = nextCursor != null && !endReached

private fun <T> CursorPageState<T>.initialLoading(): Boolean = loading && items.isEmpty()

@Composable
fun HomeScreen(
    vm: PlayerViewModel,
    playback: PlaybackUiState,
    library: LibraryUiState,
    onAlbum: (String) -> Unit,
    onPlaylist: (String) -> Unit,
    onSettings: () -> Unit,
    onLibrary: () -> Unit,
) {
    val featured = library.homeFeature
        ?: library.home.recentAlbums.firstOrNull()
        ?: library.albums.items.firstOrNull()
    val recent = library.home.recentTracks.take(4)
    val settings by vm.settings.collectAsStateWithLifecycle()
    var showShuffle by remember { mutableStateOf(false) }
    if (showShuffle) {
        ShuffleMixDialog(
            current = settings.shuffleMix,
            server = library.serverInfo,
            onDismiss = { showShuffle = false },
            onStart = { mix ->
                showShuffle = false
                vm.setShuffleMix(mix)
                vm.playShuffleMix(mix)
            },
        )
    }
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(org.melodee.android.R.drawable.melodee_logo),
                    contentDescription = null,
                    modifier = Modifier.size(38.dp),
                )
                Text("Melodee", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 10.dp).weight(1f))
                Surface(color = Raised, shape = RoundedCornerShape(30.dp)) {
                    Text(
                        library.accountName.orEmpty().ifBlank { "Connected" },
                        style = MaterialTheme.typography.labelSmall, color = Muted,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    )
                }
                IconButton(
                    onClick = { vm.refreshHomePlaylists() },
                    enabled = library.signedIn && !library.playlists.loading,
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        "Refresh playlists",
                        tint = if (library.signedIn && !library.playlists.loading) Accent else Muted,
                    )
                }
                IconButton(
                    onClick = onSettings,
                    modifier = Modifier.semantics { contentDescription = "Open settings" },
                ) {
                    AccountAvatar(library.avatar, library.accountName, 40)
                }
            }
        }
        item {
            Column(Modifier.padding(top = 4.dp, bottom = 2.dp)) {
                Text("Find your moment.", style = MaterialTheme.typography.headlineLarge)
                Text("Your library, ready for the road.", color = Muted, modifier = Modifier.padding(top = 7.dp))
            }
        }
        item {
            val connected = playback.connected
            val summary = settings.shuffleMix.summary()
            Surface(
                color = Raised,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
                    .semantics {
                        contentDescription = if (connected) {
                            "Shuffle mix. Current choice: $summary. Tap to change the mix."
                        } else {
                            "Shuffle mix. Connect to start a mix."
                        }
                    }
                    .clickable(enabled = connected, onClickLabel = "Open shuffle mix") {
                        showShuffle = true
                    },
            ) {
                Box(
                    Modifier.background(
                        Brush.linearGradient(
                            listOf(Color(0xFF38264E), Raised),
                        ),
                    ),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(54.dp).clip(RoundedCornerShape(18.dp))
                                .background(if (connected) Accent.copy(alpha = 0.22f) else Muted.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Shuffle,
                                contentDescription = null,
                                tint = if (connected) Accent else Muted,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                        Column(Modifier.weight(1f).padding(start = 16.dp, end = 10.dp)) {
                            Text(
                                "Shuffle mix",
                                style = MaterialTheme.typography.titleLarge,
                                color = if (connected) SoftWhite else Muted,
                            )
                            Text(
                                summary,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (connected) Accent else Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                            Text(
                                if (connected) "Tap to change the mix" else "Connect to start a mix",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Muted,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        Icon(
                            Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = if (connected) SoftWhite else Muted,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
            }
        }
        if (library.albums.initialLoading() && featured == null) {
            item { LoadingPanel("Fetching your catalog…") }
        }
        library.albums.error?.let { message ->
            if (featured == null) item { ErrorPanel(message, vm::refresh) }
        }
        if (featured != null) {
            item {
                Box(
                    Modifier.fillMaxWidth().height(242.dp).clip(RoundedCornerShape(24.dp))
                        .clickable { onAlbum(featured.id) },
                ) {
                    Cover(featured.artwork, Modifier.fillMaxSize(), "${featured.title} album artwork")
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC121020)), startY = 100f),
                        ),
                    )
                    Column(Modifier.align(Alignment.BottomStart).padding(22.dp)) {
                        Text("FROM YOUR LIBRARY", color = Color(0xFFE7DCF6), fontSize = 10.sp,
                            letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold)
                        Text(featured.title, color = Color.White, style = MaterialTheme.typography.headlineLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp))
                        releaseSupportingText(featured)?.let { supporting ->
                            Text(supporting, color = Color(0xFFEEE1F2), modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                    Box(Modifier.align(Alignment.BottomEnd).padding(20.dp)) {
                        PlayCircle({ vm.playAlbum(featured.id) }, enabled = playback.connected)
                    }
                }
            }
        }
        item { StatsPanel(library, vm::refreshStats) }
        val playlists = homePlaylists(
            library.playlists.items.ifEmpty { library.home.playlists } + library.home.playlists,
        )
        if (playlists.isNotEmpty()) {
            item {
                SectionHeader("Your playlists")
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    playlists.forEachIndexed { index, playlist ->
                        val colors = if (index == 0) listOf(Color(0xFF176B80), Color(0xFF123B59))
                        else listOf(Color(0xFF7847AF), Color(0xFF352049))
                        PlaylistTile(playlist, colors, Modifier.weight(1f)) { onPlaylist(playlist.id) }
                    }
                    if (playlists.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        if (recent.isNotEmpty()) {
            item {
                SectionHeader("Recently played", "Library", onLibrary)
                recent.forEach { track ->
                    TrackRow(track, { vm.play(listOf(track)) }, playing = playback.current?.id == track.id)
                }
            }
        }
        item { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun StatsPanel(library: LibraryUiState, onRefresh: () -> Unit) {
    Surface(color = Surface, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("At a glance", style = MaterialTheme.typography.titleLarge)
                    Text("Catalog and listening totals", color = Muted, style = MaterialTheme.typography.labelSmall)
                }
                if (library.statsLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp), color = Accent, strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                IconButton(onClick = onRefresh, enabled = !library.statsLoading) {
                    Icon(
                        Icons.Rounded.Refresh,
                        "Refresh statistics",
                        tint = if (library.statsLoading) Muted else Accent,
                    )
                }
            }
            val stats = library.stats
            when {
                stats == null && library.statsLoading -> {
                    StatsUnavailable("Fetching the latest numbers…")
                }
                stats == null -> {
                    StatsUnavailable(library.statsError ?: "Statistics are unavailable right now.")
                }
                else -> {
                    if (stats.catalog != null) {
                        CatalogStatsBlock(stats.catalog)
                    } else if (stats.catalogUnavailable) {
                        StatsUnavailable("Server catalog totals aren’t available right now.")
                    }
                    if (stats.listening != null) {
                        ListeningStatsBlock(stats.listening)
                    } else if (stats.listeningUnavailable) {
                        StatsUnavailable("Listening statistics aren’t available right now.")
                    }
                    if (stats.userState != null) {
                        UserStateStatsBlock(stats.userState)
                    } else if (stats.userStateUnavailable) {
                        StatsUnavailable("Library statistics aren’t available right now.")
                    }
                    library.statsError?.let { StatsUnavailable("Last refresh failed: $it") }
                    Text(
                        "Updated ${formatStatUpdated(stats.fetchedAtMillis)}",
                        color = Muted, style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogStatsBlock(stats: CatalogStats) {
    StatsGroup(
        title = "Your server",
        values = listOf(
            "Artists" to formatStatCount(stats.artists),
            "Releases" to formatStatCount(stats.releases),
            "Tracks" to formatStatCount(stats.tracks),
            "Hours" to formatStatHours(stats.totalDurationMs),
        ),
    )
}

@Composable
private fun ListeningStatsBlock(stats: ListeningStats) {
    StatsGroup(
        title = "Your listening · last 30 days",
        values = listOf(
            "Plays" to formatStatCount(stats.totals.plays),
            "Hours" to formatStatHours(stats.totals.playedMillis),
            "Artists" to formatStatCount(stats.totals.distinctArtists),
            "Releases" to formatStatCount(stats.totals.distinctReleases),
        ),
    )
    val topArtist = stats.topArtists.firstOrNull()
    val topRelease = stats.topReleases.firstOrNull()
    if (topArtist != null || topRelease != null) {
        Column(Modifier.padding(top = 10.dp)) {
            topArtist?.let {
                Text(
                    "Top artist · ${it.title} · ${formatPlayCount(it.plays)}",
                    color = Muted, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            topRelease?.let {
                Text(
                    "Top release · ${it.title} · ${formatPlayCount(it.plays)}",
                    color = Muted, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun UserStateStatsBlock(stats: UserStateSummary) {
    StatsGroup(
        title = "Your library",
        values = listOf(
            "Liked" to formatStatCount(stats.liked.toLong()),
            "Rated" to formatStatCount(stats.rated.toLong()),
            "Pinned" to formatStatCount(stats.pinned.toLong()),
            "Playlists" to formatStatCount(stats.playlists.toLong()),
        ),
    )
    if (stats.disliked > 0) {
        Text(
            "Disliked · ${formatStatCount(stats.disliked.toLong())}",
            color = Muted, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun StatsGroup(title: String, values: List<Pair<String, String>>) {
    Column(Modifier.padding(top = 16.dp)) {
        Text(
            title,
            color = Accent,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            values.forEach { (label, value) ->
                Column(Modifier.weight(1f)) {
                    Text(
                        value,
                        style = MaterialTheme.typography.titleMedium,
                        color = SoftWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        label,
                        color = Muted,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatsUnavailable(message: String) {
    Text(
        message,
        color = Muted,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 12.dp),
    )
}

private fun formatStatCount(value: Long): String =
    NumberFormat.getIntegerInstance(Locale.getDefault()).format(value)

/** A complete server total; null means the server did not publish one. */
private fun searchTotalLabel(value: Long?): String? =
    value?.let { "${formatStatCount(it)} total" }

private fun formatStatHours(milliseconds: Long): String =
    NumberFormat.getNumberInstance(Locale.getDefault()).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }.format(milliseconds / 3_600_000.0)

private fun formatPlayCount(plays: Long): String =
    "${formatStatCount(plays)} ${if (plays == 1L) "play" else "plays"}"

private fun formatStatUpdated(epochMillis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epochMillis))

@Composable
private fun PlaylistTile(
    playlist: Playlist,
    colors: List<Color>,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier.height(136.dp).clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(colors))
            .clickable(onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = Color.White.copy(alpha = .12f), modifier = Modifier.size(72.dp))
        Column {
            Text(
                when {
                    playlist.isDynamicPlaylist() -> "DYNAMIC PLAYLIST"
                    !playlist.owned -> "SHARED PLAYLIST"
                    else -> "PLAYLIST"
                },
                color = Color.White.copy(alpha = .7f), fontSize = 9.sp, letterSpacing = 1.sp,
            )
            Text(playlist.title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            Text(playlistSubtitle(playlist),
                color = Color.White.copy(alpha = .7f), fontSize = 11.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun SearchScreen(
    vm: PlayerViewModel,
    playback: PlaybackUiState,
    library: LibraryUiState,
    onAlbum: (String) -> Unit,
    onArtist: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(query) { vm.search(query) }
    val normalizedQuery = SearchPolicy.normalize(query)
    val searchable = SearchPolicy.isSearchable(normalizedQuery)
    val results = library.search
    val hasResults = results.tracks.isNotEmpty() || results.albums.isNotEmpty() ||
        results.artists.isNotEmpty()
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            PageHeader("Search", "Search your Melodee library.")
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp), singleLine = true,
                placeholder = { Text("Songs, artists, albums", color = Muted) },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear search") }
                    }
                },
                shape = RoundedCornerShape(18.dp),
            )
            if (library.searchPending) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(2.dp),
                    color = Accent,
                    trackColor = Color.Transparent,
                )
            }
        }
        when {
            normalizedQuery.isEmpty() -> {
                val albums = library.albums.items.take(2)
                if (albums.isNotEmpty()) {
                    item {
                        SectionHeader("Browse")
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            albums.forEach { album ->
                                CollectionTile(
                                    album,
                                    Modifier.weight(1f),
                                    onClick = { onAlbum(album.id) },
                                    favorite = library.listenerIndex.releaseFavorite(album.id),
                                    disliked = library.listenerIndex.releaseDisliked(album.id),
                                )
                            }
                            if (albums.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                val quick = library.home.recentTracks.take(6)
                if (quick.isNotEmpty()) {
                    item { SectionHeader("Quick picks") }
                    items(quick, key = { it.id }) { track ->
                        TrackRow(track, { vm.play(listOf(track)) }, playback.current?.id == track.id)
                    }
                }
            }
            !searchable -> {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Rounded.Search, null, tint = Muted, modifier = Modifier.size(36.dp))
                        Text(
                            "Type at least 2 characters to search.",
                            color = Muted,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                }
            }
            library.searchError != null -> {
                val message = library.searchError
                item { ErrorPanel(message) { vm.search(query) } }
            }
            (library.searchPending || library.searchLoading) && !hasResults -> {
                item { LoadingPanel("Searching…") }
            }
            !hasResults -> {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 30.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Rounded.SearchOff, null, tint = Muted, modifier = Modifier.size(44.dp))
                        Text("No matches yet", style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(top = 16.dp))
                        Text("Try a song, album or artist name.", color = Muted,
                            modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
            else -> {
                if (results.tracks.isNotEmpty()) {
                    item { SectionHeader("Songs", meta = searchTotalLabel(results.counts?.tracks)) }
                    items(results.tracks, key = { it.id }) { track ->
                        TrackRow(track, {
                            vm.play(results.tracks, results.tracks.indexOf(track))
                        }, playback.current?.id == track.id)
                    }
                }
                if (results.albums.isNotEmpty()) {
                    item { SectionHeader("Albums", meta = searchTotalLabel(results.counts?.albums)) }
                    items(results.albums, key = { it.id }) { album ->
                        AlbumRow(
                            album,
                            onClick = { vm.playAlbum(album.id) },
                            favorite = library.listenerIndex.releaseFavorite(album.id),
                            disliked = library.listenerIndex.releaseDisliked(album.id),
                        )
                    }
                }
                if (results.artists.isNotEmpty()) {
                    item { SectionHeader("Artists", meta = searchTotalLabel(results.counts?.artists)) }
                    items(results.artists, key = { it.id }) { artist ->
                        SettingRow(
                            icon = Icons.Rounded.Person,
                            title = artist.name,
                            subtitle = artist.releaseCount.takeIf { it > 0 }?.let { countLabel(it, "album") },
                            onClick = { onArtist(artist.id) },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    EntityStateBadges(
                                        library.listenerIndex.artistFavorite(artist.id),
                                        library.listenerIndex.artistDisliked(artist.id),
                                    )
                                    Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                                }
                            },
                        )
                    }
                }
                if (library.hasMoreSearchTracks || library.hasMoreSearchReleases || library.hasMoreSearchArtists) {
                    item { ShowMoreRow(library.searchLoading, vm::loadMoreSearch) }
                }
            }
        }
    }
}

@Composable
private fun AlbumRow(
    album: Album,
    onClick: () -> Unit,
    favorite: Boolean = false,
    disliked: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(album.artwork, Modifier.size(54.dp), "${album.title} artwork")
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(album.title, style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            releaseSupportingText(album)?.let { supporting ->
                Text(supporting, color = Muted, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        EntityStateBadges(favorite, disliked)
        Icon(Icons.Rounded.PlayArrow, null, tint = Muted)
    }
}

@Composable
private fun CollectionTile(
    album: Album,
    modifier: Modifier,
    onClick: () -> Unit,
    favorite: Boolean = false,
    disliked: Boolean = false,
) {
    Column(modifier.clickable(onClick = onClick)) {
        Cover(album.artwork, Modifier.fillMaxWidth().aspectRatio(1f), "${album.title} artwork")
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Text(album.title, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            EntityStateBadges(favorite, disliked, Modifier.padding(start = 6.dp))
        }
        releaseSupportingText(album)?.let { supporting ->
            Text(supporting, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun LibraryScreen(
    vm: PlayerViewModel,
    playback: PlaybackUiState,
    library: LibraryUiState,
    onAlbum: (String) -> Unit,
    onPlaylist: (String) -> Unit,
    onArtist: (String) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf("Albums") }
    val favorites = library.favorites
    // Every switch onto Playlists performs one targeted server read so playlists
    // created while the app is alive appear without a process restart. The ViewModel
    // cancels superseded refreshes and guards state with a generation token.
    LaunchedEffect(selected) {
        if (library.signedIn && !library.loading) {
            when (selected) {
                "Playlists" -> vm.refreshPlaylists(includeDynamicCounts = true)
                "Favorites" -> vm.refreshFavorites()
            }
        }
    }
    val activeTabLoading = when (selected) {
        "Albums" -> library.albums.loading
        "Artists" -> library.artists.loading
        "Playlists" -> library.playlists.loading
        "Favorites" -> library.favorites.loading || library.favoriteArtists.loading ||
            library.favoriteReleasesLoading
        else -> library.tracks.loading
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            PageHeader(
                "Your Library", "Your Melodee collection.",
                action = {
                    IconButton(
                        onClick = {
                            if (selected == "Playlists") {
                                vm.refreshPlaylists(includeDynamicCounts = true)
                            } else {
                                vm.refresh()
                            }
                        },
                        enabled = !library.loading && !activeTabLoading,
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            if (selected == "Playlists") "Refresh playlists" else "Refresh library",
                            tint = if (!library.loading && !activeTabLoading) Accent else Muted,
                        )
                    }
                },
            )
        }
        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF362547), Surface)))
                    .clickable { selected = "Favorites" }.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Favorite, null, tint = Color(0xFFEFB1E5), modifier = Modifier.size(32.dp))
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    Text("Liked songs", style = MaterialTheme.typography.titleMedium)
                    val songCount = when {
                        favorites.loading && favorites.items.isEmpty() -> "Loading liked songs…"
                        favorites.error != null && favorites.items.isEmpty() -> "Couldn't load liked songs"
                        favorites.nextCursor != null -> "${favorites.items.size}+ saved songs"
                        else -> countLabel(favorites.items.size, "saved song")
                    }
                    Text(songCount, color = Muted, style = MaterialTheme.typography.bodyMedium)
                    val releaseCount = library.favoriteReleases.size
                    val artistCount = library.favoriteArtists.items.size
                    if (releaseCount > 0 || artistCount > 0) {
                        Text(
                            listOfNotNull(
                                releaseCount.takeIf { it > 0 }?.let { countLabel(it, "favorite release") },
                                artistCount.takeIf { it > 0 }?.let { countLabel(it, "favorite artist") },
                            ).joinToString(" · "),
                            color = Muted, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("Albums", "Artists", "Playlists", "Songs", "Favorites").forEach { tab ->
                    FilterChip(selected = selected == tab, onClick = { selected = tab }, label = { Text(tab) })
                }
            }
        }
        if (library.serverInfo.supportsCatalogSort && (selected == "Albums" || selected == "Artists")) {
            item {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (selected == "Albums") {
                        AlbumSort.entries.forEach { option ->
                            FilterChip(
                                selected = library.albumSort == option,
                                onClick = { vm.setAlbumSort(option) },
                                label = { Text(option.label) },
                            )
                        }
                    } else {
                        ArtistSort.entries.forEach { option ->
                            FilterChip(
                                selected = library.artistSort == option,
                                onClick = { vm.setArtistSort(option) },
                                label = { Text(option.label) },
                            )
                        }
                    }
                }
            }
        }
        when (selected) {
            "Albums" -> {
                val albums = library.albums
                val pinnedIds = library.pinnedAlbums.map { it.id }.toSet()
                if (library.pinnedAlbums.isNotEmpty()) {
                    item { SectionHeader("Pinned") }
                    items(library.pinnedAlbums.chunked(2), key = { row ->
                        "pinned:" + row.joinToString("|") { it.id }
                    }) { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEach { album ->
                                CollectionTile(
                                    album,
                                    Modifier.weight(1f),
                                    onClick = { onAlbum(album.id) },
                                    favorite = library.listenerIndex.releaseFavorite(album.id),
                                    disliked = library.listenerIndex.releaseDisliked(album.id),
                                )
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else if (library.pinnedAlbumsLoading) {
                    item { LoadingPanel("Loading pinned albums…") }
                } else {
                    library.pinnedAlbumsError?.let { message ->
                        item { ErrorPanel(message, vm::refreshPinnedAlbums) }
                    }
                }
                if (albums.items.isEmpty() && library.pinnedAlbums.isEmpty() && !albums.loading) {
                    item { EmptyPanel("No albums yet", "No albums are available for this account.") }
                }
                albums.error?.let { item { ErrorPanel(it, vm::refresh) } }
                items(albums.items.filter { it.id !in pinnedIds }.chunked(2), key = { row ->
                    row.joinToString("|") { it.id }
                }) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row.forEach { album ->
                            CollectionTile(
                                album,
                                Modifier.weight(1f),
                                onClick = { onAlbum(album.id) },
                                favorite = library.listenerIndex.releaseFavorite(album.id),
                                disliked = library.listenerIndex.releaseDisliked(album.id),
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (albums.hasMore()) item { ShowMoreRow(albums.loadingMore, vm::loadMoreAlbums) }
                if (albums.initialLoading()) item { LoadingPanel("Loading albums…") }
            }

            "Artists" -> {
                val artists = library.artists
                if (artists.items.isEmpty() && !artists.loading) {
                    item { EmptyPanel("No artists yet", "Catalog entries appear here as you browse.") }
                }
                artists.error?.let { item { ErrorPanel(it, vm::refresh) } }
                items(artists.items, key = { it.id }) { artist ->
                    SettingRow(
                        icon = Icons.Rounded.Person,
                        title = artist.name,
                        subtitle = artist.releaseCount.takeIf { it > 0 }?.let { countLabel(it, "album") },
                        onClick = { onArtist(artist.id) },
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                EntityStateBadges(
                                    library.listenerIndex.artistFavorite(artist.id),
                                    library.listenerIndex.artistDisliked(artist.id),
                                )
                                Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                            }
                        },
                    )
                }
                if (artists.hasMore()) item { ShowMoreRow(artists.loadingMore, vm::loadMoreArtists) }
                if (artists.initialLoading()) item { LoadingPanel("Loading artists…") }
            }

            "Playlists" -> {
                val playlists = library.playlists
                if (playlists.items.isEmpty() && !playlists.loading) {
                    item { EmptyPanel("No playlists yet", "Create a playlist on your Melodee server to see it here.") }
                }
                playlists.error?.let {
                    item { ErrorPanel(it) { vm.refreshPlaylists(includeDynamicCounts = true) } }
                }
                items(playlists.items, key = { it.id }) { playlist ->
                    SettingRow(Icons.AutoMirrored.Rounded.QueueMusic, playlist.title,
                        playlistSubtitle(playlist, preferDescription = false),
                        { onPlaylist(playlist.id) },
                        trailing = { Icon(Icons.Rounded.ChevronRight, null, tint = Muted) })
                }
                if (playlists.hasMore()) item { ShowMoreRow(playlists.loadingMore, vm::loadMorePlaylists) }
                if (playlists.initialLoading()) item { LoadingPanel("Loading playlists…") }
            }

            "Favorites" -> {
                val favoriteArtists = library.favoriteArtists
                if (favorites.items.isEmpty() && favoriteArtists.items.isEmpty() &&
                    library.favoriteReleases.isEmpty() &&
                    !favorites.loading && !favoriteArtists.loading && !library.favoriteReleasesLoading
                ) {
                    item { EmptyPanel("Your favorites start here.", "Tap a heart on a song, artist or release to save it.") }
                }
                if (library.favoriteReleases.isNotEmpty()) {
                    item { SectionHeader("Releases") }
                    items(library.favoriteReleases, key = { "favorite-release-${it.id}" }) { album ->
                        AlbumRow(
                            album,
                            onClick = { onAlbum(album.id) },
                            favorite = true,
                            disliked = library.listenerIndex.releaseDisliked(album.id),
                        )
                    }
                } else if (library.favoriteReleasesLoading) {
                    item { LoadingPanel("Loading favorite releases…") }
                } else {
                    library.favoriteReleasesError?.let { item { ErrorPanel(it, vm::refreshFavorites) } }
                }
                favoriteArtists.error?.let { item { ErrorPanel(it, vm::refreshFavorites) } }
                if (favoriteArtists.items.isNotEmpty()) {
                    item { SectionHeader("Artists") }
                    items(favoriteArtists.items, key = { "favorite-artist-${it.id}" }) { artist ->
                        SettingRow(
                            icon = Icons.Rounded.Person,
                            title = artist.name,
                            subtitle = artist.releaseCount.takeIf { it > 0 }?.let { countLabel(it, "album") },
                            onClick = { onArtist(artist.id) },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    EntityStateBadges(
                                        library.listenerIndex.artistFavorite(artist.id),
                                        library.listenerIndex.artistDisliked(artist.id),
                                    )
                                    Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                                }
                            },
                        )
                    }
                    if (favoriteArtists.hasMore()) {
                        item { ShowMoreRow(favoriteArtists.loadingMore, vm::loadMoreFavoriteArtists) }
                    }
                } else if (favoriteArtists.initialLoading()) {
                    item { LoadingPanel("Loading favorite artists…") }
                }
                favorites.error?.let { item { ErrorPanel(it, vm::refreshFavorites) } }
                if (favorites.items.isNotEmpty()) item { SectionHeader("Songs") }
                items(favorites.items, key = { it.id }) { track ->
                    TrackRow(track, { vm.play(favorites.items, favorites.items.indexOf(track)) },
                        playback.current?.id == track.id)
                }
                if (favorites.hasMore()) item { ShowMoreRow(favorites.loadingMore, vm::loadMoreFavorites) }
                if (favorites.initialLoading()) item { LoadingPanel("Loading favorites…") }
            }

            else -> {
                val tracks = library.tracks
                if (tracks.items.isEmpty() && !tracks.loading) {
                    item { EmptyPanel("No songs yet", "Catalog entries appear here as you browse.") }
                }
                tracks.error?.let { item { ErrorPanel(it, vm::refresh) } }
                items(tracks.items, key = { it.id }) { track ->
                    TrackRow(track, { vm.play(tracks.items, tracks.items.indexOf(track)) },
                        playback.current?.id == track.id)
                }
                if (tracks.hasMore()) item { ShowMoreRow(tracks.loadingMore, vm::loadMoreTracks) }
                if (tracks.initialLoading()) item { LoadingPanel("Loading songs…") }
            }
        }
        item {
            Spacer(Modifier.height(20.dp))
            Text("MELODEE SERVER", color = Muted, letterSpacing = 2.sp, fontSize = 10.sp)
            Text(
                "Songs stream from your server on demand. A temporary playback buffer may remain; there is no download library.",
                color = Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
fun CollectionScreen(
    vm: PlayerViewModel,
    playback: PlaybackUiState,
    library: LibraryUiState,
    id: String,
    playlist: Boolean,
    onBack: () -> Unit,
) {
    LaunchedEffect(id, playlist) {
        if (playlist) vm.openPlaylist(id) else vm.openAlbum(id)
    }
    val album = library.selectedAlbum
    val mix = library.selectedPlaylist
    val tracks = if (playlist) library.selectedPlaylistTracks else library.selectedAlbumTracks
    val loaded = if (playlist) mix != null else album != null
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { PageHeader(if (playlist) "Playlist" else "Album", onBack = onBack) }
        if (!loaded) {
            // Do not render a placeholder title or "0 songs" while the detail is in
            // flight: those values would look like real server metadata.
            if (library.selectionError != null) {
                item {
                    ErrorPanel(library.selectionError) {
                        if (playlist) vm.openPlaylist(id) else vm.openAlbum(id)
                    }
                }
            } else {
                item { LoadingPanel(if (playlist) "Loading playlist…" else "Loading album…") }
            }
        } else {
            val title = (if (playlist) mix?.title else album?.title).orEmpty()
            val artwork = if (playlist) mix?.artwork else album?.artwork
            val songCount = if (playlist) tracks.size else maxOf(album?.trackCount ?: 0, tracks.size)
            val dynamic = playlist && mix?.isDynamicPlaylist() == true
            val countText = when {
                dynamic -> when {
                    tracks.isEmpty() -> "No songs match right now"
                    library.selectedPlaylistHasMore -> "${tracks.size}+ songs"
                    else -> countLabel(tracks.size, "song")
                }
                playlist -> countLabel(songCount, "song")
                else -> listOfNotNull(
                    album?.originalYear?.takeIf { it > 0 }?.toString(),
                    countLabel(songCount, "song"),
                    album?.let(::albumRuntimeLabel),
                ).joinToString(" · ")
            }
            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    artwork?.let {
                        Cover(it, Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f), "$title artwork")
                    }
                }
            }
            item {
                Text(
                    title,
                    style = MaterialTheme.typography.headlineLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val supporting = if (playlist) {
                    mix?.description?.takeIf { it.isNotBlank() }
                } else {
                    album?.artist?.takeIf { it.isNotBlank() }
                }
                supporting?.let {
                    Text(
                        it,
                        color = Muted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Text(
                    countText,
                    color = Muted,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!playlist && album != null) {
                        IconButton(onClick = { vm.favoriteAlbum(album.id) }) {
                            Icon(
                                if (album.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                if (album.favorite) "Remove from favorites" else "Add to favorites",
                                tint = if (album.favorite) Accent else SoftWhite,
                            )
                        }
                        IconButton(onClick = { vm.dislikeAlbum(album.id) }) {
                            Icon(
                                Icons.Rounded.ThumbDown,
                                if (album.disliked) "Remove dislike" else "Dislike",
                                tint = if (album.disliked) SoftWhite else Muted,
                            )
                        }
                        IconButton(onClick = { vm.pinAlbum(album.id) }) {
                            Icon(
                                Icons.Rounded.PushPin,
                                if (album.pinned) "Unpin" else "Pin",
                                tint = if (album.pinned) Accent else Muted,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Button(
                        onClick = { if (playlist) vm.playPlaylist(id) else vm.playAlbum(id) },
                        enabled = playback.connected && tracks.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (playlist) "Play playlist" else "Play album")
                    }
                }
                if (!playlist && album != null) {
                    RatingRow(album.rating, { vm.rateAlbum(album.id, it) })
                }
            }
            if (library.selectionError != null) {
                item {
                    ErrorPanel(library.selectionError) {
                        if (playlist) vm.openPlaylist(id) else vm.openAlbum(id)
                    }
                }
            } else if (tracks.isEmpty()) {
                item {
                    if (dynamic) {
                        EmptyPanel("No songs match right now", "This dynamic playlist has no eligible songs for the current account.")
                    } else {
                        EmptyPanel("No songs available", "This collection does not contain available songs.")
                    }
                }
            } else {
                itemsIndexed(tracks, key = { index, track -> "${track.id}-$index" }) { index, track ->
                    TrackRow(track, { vm.play(tracks, index) },
                        playback.current?.id == track.id)
                }
            }
        }
    }
}

@Composable
fun ArtistScreen(
    vm: PlayerViewModel,
    playback: PlaybackUiState,
    library: LibraryUiState,
    id: String,
    onBack: () -> Unit,
    onAlbum: (String) -> Unit,
    onArtist: (String) -> Unit,
) {
    LaunchedEffect(id) { vm.selectArtist(id) }
    val artist = library.selectedArtist
    val releases = library.artistReleases
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { PageHeader("Artist", onBack = onBack) }
        if (library.selectionLoading && artist == null) {
            item { LoadingPanel("Loading artist…") }
        } else if (artist == null) {
            item { ErrorPanel(library.selectionError ?: "Artist not found", { vm.openArtist(id) }) }
        } else {
            item {
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Cover(artist.artwork, Modifier.size(112.dp), "${artist.name} artwork")
                        Column(Modifier.weight(1f).padding(start = 18.dp)) {
                            Text(
                                artist.name,
                                style = MaterialTheme.typography.headlineMedium,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                countLabel(artist.releaseCount, "album") + " · " +
                                    countLabel(artist.trackCreditCount, "song"),
                                color = Muted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        IconButton(onClick = { vm.favoriteArtist(artist.id) }) {
                            Icon(
                                if (artist.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                if (artist.favorite) "Remove from favorites" else "Add to favorites",
                                tint = if (artist.favorite) Accent else SoftWhite,
                            )
                        }
                        IconButton(onClick = { vm.dislikeArtist(artist.id) }) {
                            Icon(
                                Icons.Rounded.ThumbDown,
                                if (artist.disliked) "Remove dislike" else "Dislike",
                                tint = if (artist.disliked) SoftWhite else Muted,
                            )
                        }
                        IconButton(onClick = { vm.pinArtist(artist.id) }) {
                            Icon(
                                Icons.Rounded.PushPin,
                                if (artist.pinned) "Unpin" else "Pin",
                                tint = if (artist.pinned) Accent else Muted,
                            )
                        }
                    }
                    RatingRow(artist.rating, { vm.rateArtist(artist.id, it) })
                }
            }
            val albums = releases.items
            if (albums.isNotEmpty()) {
                item { SectionHeader("Albums") }
                items(albums.chunked(2), key = { row -> "artist-albums:" + row.joinToString("|") { it.id } }) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row.forEach { album ->
                            Column(Modifier.weight(1f).clickable { onAlbum(album.id) }) {
                                Cover(album.artwork, Modifier.fillMaxWidth().aspectRatio(1f), "${album.title} artwork")
                                Text(album.title, style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 10.dp))
                                album.originalYear.takeIf { it > 0 }?.let { year ->
                                    Text(
                                        year.toString(),
                                        color = Muted, fontSize = 11.sp, maxLines = 1,
                                    )
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (releases.hasMore()) item { ShowMoreRow(releases.loadingMore, vm::loadMoreArtistReleases) }
            } else if (releases.initialLoading()) {
                item { LoadingPanel("Loading albums…") }
            } else if (releases.error != null) {
                item { ErrorPanel(releases.error!!) { vm.openArtist(id) } }
            } else {
                item { EmptyPanel("No albums", "This artist has no readable releases for this account.") }
            }
            val relationships = library.selectedArtistRelationships
            if (relationships.isNotEmpty()) {
                item { SectionHeader("Related artists") }
                items(relationships, key = { "related-artist-${it.id}" }) { relationship ->
                    val subtitle = listOfNotNull(
                        relationship.label.takeIf { it.isNotBlank() },
                        "Retired".takeIf { relationship.relatedArtistRetired },
                        "Ended".takeIf { relationship.ended },
                    ).joinToString(" · ").ifBlank { null }
                    SettingRow(
                        icon = Icons.Rounded.Person,
                        title = relationship.relatedArtistName,
                        subtitle = subtitle,
                        onClick = { onArtist(relationship.relatedArtistId) },
                        trailing = { Icon(Icons.Rounded.ChevronRight, null, tint = Muted) },
                    )
                }
            }
        }
    }
}

@Composable
fun ShowMoreRow(loading: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        OutlinedButton(onClick = onClick, enabled = !loading) {
            if (loading) CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Accent, strokeWidth = 2.dp)
            else Text("Show more")
        }
    }
}

@Composable
fun LoadingPanel(message: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = Accent)
        Text(message, color = Muted, modifier = Modifier.padding(top = 14.dp))
    }
}

@Composable
fun ErrorPanel(message: String, onRetry: () -> Unit) {
    Surface(color = Raised, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(18.dp)) {
            Text("Something needs attention", style = MaterialTheme.typography.titleMedium)
            Text(message, color = Muted, modifier = Modifier.padding(top = 8.dp))
            TextButton(onClick = onRetry, modifier = Modifier.padding(top = 6.dp)) { Text("Try again") }
        }
    }
}

@Composable
fun EmptyPanel(title: String, subtitle: String) {
    Surface(color = Surface, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, color = Muted, modifier = Modifier.padding(top = 8.dp))
        }
    }
}
