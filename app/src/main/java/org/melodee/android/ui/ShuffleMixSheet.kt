package org.melodee.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.melodee.android.live.auth.ServerInfo
import org.melodee.android.model.ShuffleMix
import org.melodee.android.model.ShuffleSource

/**
 * Configure the Home shuffle mix.
 *
 * Community sources stay disabled until the connected server advertises both the
 * extended mix filters and community aggregates; the app never sends a filter the
 * server would silently ignore.
 */
@Composable
fun ShuffleMixDialog(
    current: ShuffleMix,
    server: ServerInfo,
    onDismiss: () -> Unit,
    onStart: (ShuffleMix) -> Unit,
) {
    var source by remember { mutableStateOf(current.source) }
    var minRating by remember { mutableIntStateOf(current.minRating) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Shuffle mix") },
        text = {
            Column {
                Text("Choose the songs this mix draws from.", color = Muted)
                Column(Modifier.padding(top = 10.dp)) {
                    SourceOption(
                        label = "Everything",
                        description = "A random mix of your library",
                        selected = source == ShuffleSource.EVERYTHING,
                        onClick = { source = ShuffleSource.EVERYTHING },
                    )
                    SourceOption(
                        label = "Your favorites",
                        description = "Only songs you have hearted",
                        selected = source == ShuffleSource.FAVORITES,
                        onClick = { source = ShuffleSource.FAVORITES },
                    )
                    SourceOption(
                        label = "Your rated songs",
                        description = "Only songs you rated at least $minRating stars",
                        selected = source == ShuffleSource.MY_RATED,
                        onClick = { source = ShuffleSource.MY_RATED },
                    )
                    val communityAvailable = server.mixFilters && server.communityRatings
                    SourceOption(
                        label = "Community rated",
                        description = if (communityAvailable) {
                            "Songs the community rated at least $minRating stars"
                        } else {
                            "Not available on this server"
                        },
                        selected = source == ShuffleSource.COMMUNITY_RATED,
                        enabled = communityAvailable,
                        onClick = { source = ShuffleSource.COMMUNITY_RATED },
                    )
                }
                if (source == ShuffleSource.MY_RATED || source == ShuffleSource.COMMUNITY_RATED) {
                    Text(
                        "At least",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        (1..5).forEach { value ->
                            IconButton(onClick = { minRating = value }, modifier = Modifier.size(44.dp)) {
                                Icon(
                                    Icons.Rounded.Star,
                                    contentDescription = "At least $value stars",
                                    tint = if (value <= minRating) Accent else Muted,
                                )
                            }
                        }
                        Text("$minRating stars", color = Muted)
                    }
                }
                Text(
                    "Disliked songs, releases and artists are always left out.",
                    color = Muted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 14.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onStart(ShuffleMix(source = source, minRating = minRating)) },
            ) { Text("Shuffle now") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun SourceOption(
    label: String,
    description: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Column(Modifier.padding(start = 4.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) SoftWhite else Muted,
            )
            Text(
                description,
                color = Muted,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
