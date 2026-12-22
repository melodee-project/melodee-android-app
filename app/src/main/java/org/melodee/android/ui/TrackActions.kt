package org.melodee.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.melodee.android.model.Track
import org.melodee.android.model.addablePlaylists
import org.melodee.android.model.playlistSubtitle
import org.melodee.android.playback.LibraryUiState
import org.melodee.android.playback.PlayerViewModel

/**
 * The one long-press track surface: favorite, dislike and Add to playlist.
 *
 * The dialog reads state from the authoritative row/index data it was opened with
 * and keeps the list underneath untouched, so a toggle does not close the user's
 * place in a long list.
 */
@Composable
fun TrackActionsDialog(
    vm: PlayerViewModel,
    library: LibraryUiState,
    track: Track,
    onDismiss: () -> Unit,
) {
    var showPlaylists by remember(track.id) { mutableStateOf(false) }
    val favorite = library.favoriteState(track)
    val disliked = library.dislikedState(track)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Track actions", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Cover(track.artwork, Modifier.size(56.dp), "${track.title} artwork")
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(
                            track.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        trackSupportingText(track)?.let {
                            Text(it, color = Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { vm.favorite(track.id) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (favorite) "Remove from favorites" else "Add to favorites",
                            tint = if (favorite) Accent else Muted,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (favorite) "Favorited" else "Favorite")
                    }
                    OutlinedButton(
                        onClick = { vm.dislikeTrack(track.id) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Rounded.ThumbDown,
                            contentDescription = if (disliked) "Remove dislike" else "Dislike",
                            tint = if (disliked) SoftWhite else Muted,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (disliked) "Disliked" else "Dislike")
                    }
                }
                TextButton(
                    onClick = { showPlaylists = true },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = Accent)
                    Spacer(Modifier.width(8.dp))
                    Text("Add to playlist", color = Accent)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )

    if (showPlaylists) {
        AddToPlaylistDialog(
            vm = vm,
            library = library,
            track = track,
            onDismiss = { showPlaylists = false },
            onAdded = {
                showPlaylists = false
                onDismiss()
            },
        )
    }
}

@Composable
private fun AddToPlaylistDialog(
    vm: PlayerViewModel,
    library: LibraryUiState,
    track: Track,
    onDismiss: () -> Unit,
    onAdded: () -> Unit,
) {
    // Dynamic playlists are evaluated definitions, not stored entry rows; the
    // append contract rejects them with 409, so only static/concert playlists are
    // valid Add-to-playlist targets.
    val owned = addablePlaylists(library.playlists.items)
    var title by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(owned.isEmpty()) {
        if (owned.isEmpty() && !library.playlists.loading) {
            vm.refreshPlaylists(includeDynamicCounts = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to playlist") },
        text = {
            Column {
                Text(
                    track.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (owned.isEmpty() && library.playlists.loading) {
                    LoadingPanel("Loading your playlists…")
                } else if (owned.isEmpty()) {
                    Text(
                        "You don't own any playlists yet. Create one below.",
                        color = Muted,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                } else {
                    Column(
                        Modifier.padding(top = 8.dp).heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        owned.forEach { playlist ->
                            SettingRow(
                                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                                title = playlist.title,
                                subtitle = playlistSubtitle(playlist, preferDescription = false),
                                onClick = {
                                    if (!busy) {
                                        busy = true
                                        error = null
                                        scope.launch {
                                            vm.addTrackToPlaylist(playlist.id, track.id)
                                                .onSuccess { onAdded() }
                                                .onFailure {
                                                    busy = false
                                                    error = it.message ?: "Couldn't add that track."
                                                }
                                        }
                                    }
                                },
                                trailing = { Icon(Icons.Rounded.ChevronRight, null, tint = Muted) },
                            )
                        }
                    }
                }
                Text(
                    if (owned.isEmpty()) "New playlist" else "Or create a new playlist",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 16.dp),
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(200); error = null },
                    singleLine = true,
                    label = { Text("Playlist name") },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    enabled = !busy,
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
                if (busy) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Adding…", color = Muted)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && title.trim().isNotEmpty(),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        vm.createPlaylistWithTrack(title, track.id)
                            .onSuccess { onAdded() }
                            .onFailure {
                                busy = false
                                error = it.message ?: "Couldn't create that playlist."
                            }
                    }
                },
            ) { Text("Create and add") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

/** The freshest loaded copy of a track, so a heart toggle updates in place. */
internal fun LibraryUiState.currentTrack(track: Track): Track =
    sequenceOf(
        favorites.items,
        tracks.items,
        home.recentTracks,
        search.tracks,
        selectedAlbumTracks,
        selectedPlaylistTracks,
    ).flatten().firstOrNull { it.id == track.id } ?: track

/**
 * Authoritative Favorite state for the track-action surface.
 *
 * A successful toggle outranks every row snapshot: unfavoriting from the Favorites
 * page removes the row, so looking only at loaded rows would fall back to the stale
 * copy the dialog opened with and keep showing "Favorited".
 */
internal fun LibraryUiState.favoriteState(track: Track): Boolean =
    trackFavoriteOverrides[track.id]
        ?: (currentTrack(track).favorite || listenerIndex.trackFavorite(track.id))

internal fun LibraryUiState.dislikedState(track: Track): Boolean =
    trackDislikeOverrides[track.id]
        ?: (currentTrack(track).disliked || listenerIndex.trackDisliked(track.id))
