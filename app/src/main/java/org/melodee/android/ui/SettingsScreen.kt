package org.melodee.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.melodee.android.BuildConfig
import org.melodee.android.LOCAL_NETWORK_PERMISSION
import org.melodee.android.R
import org.melodee.android.data.UserSettings
import org.melodee.android.findActivity
import org.melodee.android.hasLocalNetworkAccess
import org.melodee.android.openAppPermissionSettings
import org.melodee.android.playback.LibraryUiState
import org.melodee.android.playback.PlayerViewModel
import org.melodee.android.requiresLocalNetworkPermission
import org.melodee.android.shouldOpenSystemSettingsForPermission

@Composable
fun SettingsScreen(vm: PlayerViewModel, settings: UserSettings, library: LibraryUiState, onConnect: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showAuto by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showAccess by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var localNetworkGranted by remember { mutableStateOf(hasLocalNetworkAccess(context)) }
    var localNetworkDeniedOnce by rememberSaveable { mutableStateOf(false) }
    val localNetworkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        localNetworkGranted = granted
        if (granted) {
            if (library.signedIn) vm.refresh()
        } else {
            localNetworkDeniedOnce = true
        }
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && requiresLocalNetworkPermission()) {
                val nowGranted = hasLocalNetworkAccess(context)
                if (nowGranted && !localNetworkGranted && library.signedIn) {
                    vm.refresh()
                }
                localNetworkGranted = nowGranted
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { PageHeader("Settings", "Make yourself at home.") }
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.melodee_logo), "Melodee logo", Modifier.size(72.dp))
                Column(Modifier.padding(start = 18.dp)) {
                    Text("Melodee", style = MaterialTheme.typography.titleLarge)
                    Text("Your music, everywhere.", color = Muted, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        item { SectionHeader("Your Melodee server") }
        if (library.signedIn) {
            item {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(Surface).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AccountAvatar(library.avatar, library.accountName, 44)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(library.accountName ?: "Connected", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Streaming from your Melodee server.",
                            color = Muted,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                    TextButton(onClick = { confirmSignOut = true }) { Text("Sign out") }
                }
            }
            item {
                SettingRow(
                    Icons.Rounded.Key, "Device access",
                    if (library.credentialKind == "SESSION") "Renewable server session"
                    else "Approved device credential",
                    { showAccess = true },
                    trailing = { Icon(Icons.Rounded.ChevronRight, null, tint = Muted) },
                )
            }
        } else {
            item {
                SettingRow(
                    Icons.Rounded.Cloud, "Connect to Melodee",
                    "Sign in to stream your own library.", onConnect,
                    trailing = { Icon(Icons.Rounded.ChevronRight, null, tint = Muted) },
                )
            }
        }
        if (requiresLocalNetworkPermission()) {
            item {
                SettingRow(
                    Icons.Rounded.Wifi,
                    "Local network access",
                    if (localNetworkGranted) {
                        "Allowed for Melodee servers on your Wi-Fi."
                    } else {
                        "Allow access to reach Melodee servers on your Wi-Fi."
                    },
                    onClick = if (localNetworkGranted) {
                        null
                    } else {
                        {
                            val showRationale = context.findActivity()?.let { activity ->
                                ActivityCompat.shouldShowRequestPermissionRationale(
                                    activity,
                                    LOCAL_NETWORK_PERMISSION,
                                )
                            } ?: false
                            if (shouldOpenSystemSettingsForPermission(localNetworkDeniedOnce, showRationale)) {
                                openAppPermissionSettings(context)
                            } else {
                                localNetworkLauncher.launch(LOCAL_NETWORK_PERMISSION)
                            }
                        }
                    },
                    trailing = {
                        if (localNetworkGranted) {
                            Icon(Icons.Rounded.Check, null, tint = Accent)
                        } else {
                            Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                        }
                    },
                )
            }
        }
        item { SectionHeader("Your listening experience") }
        item {
            SettingRow(
                Icons.Rounded.History, "Remember my place", "Restore the queue when you return.",
                trailing = { Switch(checked = settings.rememberPosition, onCheckedChange = vm::rememberPosition) },
            )
        }
        item {
            SettingRow(
                Icons.Rounded.Headphones, "Pause on disconnect", "Pause when headphones disconnect.",
                trailing = { Switch(checked = settings.pauseOnDisconnect, onCheckedChange = vm::pauseOnDisconnect) },
            )
        }
        item { SectionHeader("Connected experiences") }
        item {
            SettingRow(
                Icons.Rounded.DirectionsCar, "Android Auto", "Browse and play from your car.", { showAuto = true },
                trailing = { Icon(Icons.Rounded.ChevronRight, null, tint = Muted) },
            )
        }
        item { SectionHeader("About") }
        item {
            SettingRow(
                Icons.Rounded.Info, "About Melodee", "Version ${BuildConfig.VERSION_NAME}", { showAbout = true },
                trailing = { Icon(Icons.Rounded.ChevronRight, null, tint = Muted) },
            )
        }
        item {
            Surface(color = Raised, shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(18.dp)) {
                    Text("Streaming from your library", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Music streams from your Melodee server. A temporary playback buffer may remain " +
                            "for uninterrupted playback; there is no download library.",
                        color = Muted, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
    if (showAccess) AlertDialog(
        onDismissRequest = { showAccess = false },
        title = { Text("Device access") },
        text = {
            Column {
                if (library.credentialKind == "SESSION") {
                    Text("This install holds a renewable Melodee session credential.")
                } else {
                    Text(
                        "This install holds a device credential approved in your browser. " +
                            "Melodee's device grant is not renewable: when it ends you will be asked " +
                            "to approve this device again.",
                    )
                }
                if (library.credentialExpiresAtMillis > 0) {
                    Text(
                        "Expires ${formatExpiry(library.credentialExpiresAtMillis)}.",
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                if (library.credentialScopes.isNotEmpty()) {
                    Text(
                        "Granted access: ${library.credentialScopes.sorted().joinToString(", ")}",
                        color = Muted,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { showAccess = false }) { Text("Close") } },
    )
    if (showAuto) AlertDialog(
        onDismissRequest = { showAuto = false },
        icon = { Icon(Icons.Rounded.DirectionsCar, null, tint = Accent) },
        title = { Text("Music for the road") },
        text = {
            Text(
                "Connect your phone to Android Auto, then select Melodee in the car's media apps. " +
                    "Your phone and car share one player and queue.\n\n" +
                    "Vehicle availability and automatic resumption depend on Android Auto and your " +
                    "car's settings. The app cannot force automatic launch.",
            )
        },
        confirmButton = { TextButton(onClick = { showAuto = false }) { Text("Got it") } },
    )
    if (showAbout) AlertDialog(
        onDismissRequest = { showAbout = false },
        title = { Text("About Melodee") },
        text = {
            Column {
                Text(
                    "A calm home for your music.\n\nNative Android with a shared background player, " +
                        "Android Auto discovery and account-scoped authentication. No telemetry, " +
                        "no user-managed downloads.",
                )
                Spacer(Modifier.height(18.dp))
                AboutVersion("App version", BuildConfig.VERSION_NAME)
                AboutVersion(
                    "Melodee server",
                    library.serverInfo.serverVersion.ifBlank {
                        if (library.signedIn) "Unavailable" else "Not connected"
                    },
                )
                AboutVersion(
                    "Native API",
                    library.serverInfo.apiVersion.ifBlank {
                        if (library.signedIn) "Unavailable" else "Not connected"
                    },
                )
                if (library.signedIn) {
                    TextButton(
                        onClick = { vm.refreshServerInfo() },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text("Refresh server information", color = Accent) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showAbout = false }) { Text("Close") } },
    )
    if (confirmSignOut) AlertDialog(
        onDismissRequest = { confirmSignOut = false },
        title = { Text("Sign out of Melodee?") },
        text = {
            Text(
                "Credentials and temporary account audio will be removed. Your queue identity and " +
                    "position are cleared for this account.",
            )
        },
        confirmButton = {
            TextButton(onClick = { confirmSignOut = false; vm.signOut() }) { Text("Sign out") }
        },
        dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AboutVersion(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = SoftWhite)
    }
}

private fun formatExpiry(epochMillis: Long): String = runCatching {
    DateTimeFormatter.ofPattern("d MMM yyyy HH:mm")
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(epochMillis))
}.getOrDefault("soon")
