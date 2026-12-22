package org.melodee.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import org.melodee.android.model.Artwork
import org.melodee.android.model.Track
import org.melodee.android.playback.PlaybackUiState

@Composable
fun Cover(artwork: Artwork, modifier: Modifier = Modifier, description: String? = null) {
    val clipped = modifier.clip(RoundedCornerShape(18.dp))
    when (artwork) {
        is Artwork.Local -> Image(painterResource(artwork.drawableRes), description, clipped, contentScale = ContentScale.Crop)
        is Artwork.Remote -> AsyncImage(
            model = artwork.url,
            contentDescription = description,
            modifier = clipped,
            contentScale = ContentScale.Crop,
        )
    }
}

@Composable
fun Cover(@DrawableRes art: Int, modifier: Modifier = Modifier, description: String? = null) =
    Cover(Artwork.Local(art), modifier, description)

/**
 * The account avatar with an honest initial fallback.
 *
 * The server may have no custom avatar, may be an older deployment, or can be
 * offline; none of those cases should render a broken image or the generic person
 * glyph when the display name is already known.
 */
@Composable
fun AccountAvatar(avatar: Artwork?, name: String?, size: Int = 36) {
    var failed by remember(avatar) { mutableStateOf(false) }
    val url = (avatar as? Artwork.Remote)?.url
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(Raised),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null && !failed) {
            AsyncImage(
                model = url,
                contentDescription = "Your avatar",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onError = { failed = true },
            )
        } else {
            Text(
                name.orEmpty().trim().take(1).uppercase().ifEmpty { "M" },
                color = SoftWhite,
                fontWeight = FontWeight.SemiBold,
                fontSize = (size / 2.4f).sp,
            )
        }
    }
}

@Composable
fun PageHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null,
    action: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Spacer(Modifier.width(4.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = SoftWhite)
            if (subtitle != null) Text(subtitle, color = Muted, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp))
        }
        action?.invoke()
    }
}

@Composable
fun SectionHeader(
    title: String,
    actionLabel: String? = null,
    action: () -> Unit = {},
    meta: String? = null,
) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        meta?.let {
            Text(
                it,
                color = Muted,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(end = 8.dp),
            )
        }
        if (actionLabel != null) TextButton(onClick = action) { Text(actionLabel, color = Accent) }
    }
}

@Composable
fun PlayCircle(onClick: () -> Unit, playing: Boolean = false, size: Int = 52, enabled: Boolean = true) {
    FilledIconButton(onClick, modifier = Modifier.size(size.dp), enabled = enabled,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = SoftWhite, contentColor = Ink)) {
        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            if (playing) "Pause" else "Play", modifier = Modifier.size((size / 2).dp))
    }
}

/** The app shell installs the one long-press handler for every track row. */
val LocalTrackActions = staticCompositionLocalOf<((Track) -> Unit)?> { null }

/** Account-scoped favorite/dislike facts, available without threading params. */
val LocalListenerIndex = staticCompositionLocalOf<org.melodee.android.model.ListenerIndex> {
    org.melodee.android.model.ListenerIndex()
}

/** Bounded per-track context resolution for older list payloads. */
val LocalTrackContextRequest = staticCompositionLocalOf<((Track) -> Unit)?> { null }
val LocalTrackContexts = staticCompositionLocalOf<Map<String, Track>> { emptyMap() }

@Composable
fun EntityStateBadges(favorite: Boolean, disliked: Boolean, modifier: Modifier = Modifier) {
    if (!favorite && !disliked) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (favorite) Icon(Icons.Rounded.Favorite, "Favorited", tint = Accent, modifier = Modifier.size(16.dp))
        if (disliked) Icon(Icons.Rounded.ThumbDown, "Disliked", tint = Muted, modifier = Modifier.size(16.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(track: Track, onClick: () -> Unit,
    playing: Boolean = false, trailing: @Composable (() -> Unit)? = null) {
    val longPress = LocalTrackActions.current
    val listenerIndex = LocalListenerIndex.current
    val requestContext = LocalTrackContextRequest.current
    val resolved = LocalTrackContexts.current[track.id]
    val display = if (resolved != null) {
        track.copy(
            artist = resolved.artist.ifBlank { track.artist },
            artistId = resolved.artistId.ifBlank { track.artistId },
            albumId = resolved.albumId.ifBlank { track.albumId },
            albumTitle = resolved.albumTitle.ifBlank { track.albumTitle },
            releaseYear = resolved.releaseYear.takeIf { it > 0 } ?: track.releaseYear,
            durationMs = if (track.durationMs > 0) track.durationMs else resolved.durationMs,
            artwork = resolved.artwork,
        )
    } else {
        track
    }
    val favorite = track.favorite || listenerIndex.trackFavorite(track.id)
    val disliked = track.disliked || listenerIndex.trackDisliked(track.id)
    LaunchedEffect(track.id, track.artist, track.albumTitle, track.releaseYear) {
        if (requestContext != null &&
            (display.artist.isBlank() || display.albumTitle.isBlank() || display.releaseYear == 0)
        ) {
            requestContext(track)
        }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = longPress?.let { action -> { action(track) } },
                onLongClickLabel = if (longPress != null) "Track actions" else null,
            )
            .padding(vertical = 10.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(display.artwork, Modifier.size(54.dp), "${display.title} artwork")
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(display.title, style = MaterialTheme.typography.titleMedium, color = if (playing) Accent else SoftWhite,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            trackSupportingText(display)?.let { supporting ->
                Text(
                    supporting,
                    color = Muted, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        EntityStateBadges(favorite, disliked, Modifier.padding(start = 8.dp))
        if (display.durationMs > 0) {
            Text(
                formatTime(display.durationMs),
                color = Muted,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (trailing != null) trailing()
        else Icon(if (playing) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow,
            null, tint = if (playing) Accent else Muted, modifier = Modifier.size(24.dp))
    }
}

/**
 * Supporting text a Track summary can honestly provide.
 *
 * Newer list responses carry artist/release/year context. Older summaries only
 * carry a title, so every segment is optional and the brand is never substituted
 * for a missing artist.
 */
fun trackSupportingText(track: Track): String? {
    val parts = buildList {
        track.artist.trim().takeIf { it.isNotEmpty() }?.let(::add)
        track.albumTitle.trim().takeIf { it.isNotEmpty() && it != track.artist.trim() }?.let(::add)
        track.releaseYear.takeIf { it > 0 }?.let { add(it.toString()) }
    }
    return parts.joinToString(" · ").ifEmpty { null }
}

/** The one supporting line for a Release: performing artist and original year. */
fun releaseSupportingText(album: org.melodee.android.model.Album): String? {
    val parts = buildList {
        album.artist.trim().takeIf { it.isNotEmpty() }?.let(::add)
        album.originalYear.takeIf { it > 0 }?.let { add(it.toString()) }
    }
    return parts.joinToString(" · ").ifEmpty { null }
}

/** One correct singular/plural noun for a loaded, possibly partial count. */
fun countLabel(count: Int, singular: String, plural: String = "${singular}s"): String =
    "$count ${if (count == 1) singular else plural}"

@Composable
fun MiniPlayer(state: PlaybackUiState, onOpen: () -> Unit, onPlay: () -> Unit, onNext: () -> Unit) {
    val track = state.current ?: return
    Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).clip(RoundedCornerShape(18.dp))
        .background(Raised).clickable(onClickLabel = "Open player", onClick = onOpen)
        .testTag("mini-player")) {
        Row(Modifier.padding(start = 10.dp, top = 9.dp, bottom = 9.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Cover(track.artwork, Modifier.size(44.dp), "${track.title} artwork")
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(track.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                trackSupportingText(track)?.let { supporting ->
                    Text(supporting, color = Muted, style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onPlay) {
                Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.isPlaying) "Pause" else "Play")
            }
            IconButton(onClick = onNext) { Icon(Icons.Rounded.SkipNext, "Next track") }
        }
        LinearProgressIndicator(
            progress = { if (state.durationMs == 0L) 0f else (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(2.dp), color = Accent, trackColor = Color.Transparent,
        )
    }
}

@Composable
fun SettingRow(icon: ImageVector, title: String, subtitle: String? = null, onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null) {
    val modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface)
    Row((if (onClick != null) modifier.clickable(onClick = onClick) else modifier)
        .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Accent, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 3.dp))
            }
        }
        trailing?.invoke()
    }
}

/**
 * The one 1–5 rating control.
 *
 * [compact] shares the width the caller gives it between the five stars, so the
 * player can place the rating on the same line as its favorite/dislike/pin
 * actions on a 360 dp-wide phone. Tapping the active star still clears the
 * rating, which is the compact row's only clear affordance.
 */
@Composable
fun RatingRow(
    rating: Int,
    onRate: (Int) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        (1..5).forEach { star ->
            IconButton(
                onClick = { onRate(if (rating == star) 0 else star) },
                modifier = if (compact) Modifier.weight(1f).height(44.dp) else Modifier.size(38.dp),
            ) {
                Icon(
                    if (star <= rating) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = if (star <= rating) "Clear $star-star rating" else "Rate $star stars",
                    tint = if (star <= rating) Accent else Muted,
                    modifier = Modifier.size(if (compact) 22.dp else 24.dp),
                )
            }
        }
        if (!compact && rating > 0) {
            TextButton(onClick = { onRate(0) }) { Text("Clear", color = Accent) }
        }
    }
}

fun formatTime(milliseconds: Long): String {
    val seconds = (milliseconds / 1_000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
