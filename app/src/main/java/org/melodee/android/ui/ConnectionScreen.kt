package org.melodee.android.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.melodee.android.LOCAL_NETWORK_PERMISSION
import org.melodee.android.findActivity
import org.melodee.android.hasLocalNetworkAccess
import org.melodee.android.ignoreFailure
import org.melodee.android.live.auth.DeviceLoginPrompt
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.openAppPermissionSettings
import org.melodee.android.playback.PlayerViewModel
import org.melodee.android.requiresLocalNetworkPermission
import org.melodee.android.shouldOpenSystemSettingsForPermission

/**
 * Device-authorization sign-in.
 *
 * The app never collects a password. It shows a short code and sends the user to the
 * server's own approval page in the system browser, where the deployment's supported
 * sign-in methods apply. No credential is reported as active until the server issues
 * one after approval.
 */
@Composable
fun ConnectionScreen(vm: PlayerViewModel, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var origin by rememberSaveable { mutableStateOf("") }
    var prefillAttempted by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<DeviceLoginPrompt?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var localNetworkGranted by remember { mutableStateOf(hasLocalNetworkAccess(context)) }
    var localNetworkPrompted by rememberSaveable { mutableStateOf(false) }
    var localNetworkDeniedOnce by rememberSaveable { mutableStateOf(false) }
    fun startSignIn() {
        busy = true
        error = null
        notice = null
        vm.beginSignIn(
            origin = origin,
            onPrompt = { issued ->
                prompt = issued
                notice = "Approve code ${issued.userCode} on your server to finish signing in."
                openInBrowser(context, approvalUri(issued))
            },
            onResult = { result ->
                busy = false
                prompt = null
                when (result) {
                    is LiveLoginResult.Success -> notice =
                        "Approved. Your Melodee catalog is ready."
                    is LiveLoginResult.Failure -> {
                        error = result.message
                        notice = null
                    }
                    LiveLoginResult.Cancelled -> notice = "Sign-in cancelled."
                }
            },
        )
    }
    val signInPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        localNetworkGranted = granted
        if (!granted) localNetworkDeniedOnce = true
        startSignIn()
    }
    val retryPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        localNetworkGranted = granted
        if (granted) {
            error = null
            notice = "Local network access allowed. Try connecting again."
        } else {
            localNetworkDeniedOnce = true
        }
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && requiresLocalNetworkPermission()) {
                localNetworkGranted = hasLocalNetworkAccess(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        if (!prefillAttempted) {
            val saved = vm.lastServerAddress()
            if (origin.isBlank() && !saved.isNullOrBlank()) origin = saved
            prefillAttempted = true
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        PageHeader("Sign in to Melodee", "Approve this device on your Melodee server.", onBack)
        Text(
            "Melodee opens your server's approval page in your browser. Sign in there with " +
                "whatever method your server supports, then approve the code shown here. " +
                "The app never sees your password.",
            color = Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
        )
        OutlinedTextField(
            value = origin, onValueChange = { origin = it; error = null },
            label = { Text("Server address") }, singleLine = true,
            placeholder = { Text("https://music.example.com") },
            leadingIcon = { Icon(Icons.Rounded.Cloud, null) },
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp), enabled = !busy,
        )
        error?.let {
            Surface(
                color = Raised, shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(14.dp))
            }
            if (requiresLocalNetworkPermission() && !localNetworkGranted) {
                OutlinedButton(
                    onClick = {
                        val showRationale = context.findActivity()?.let { activity ->
                            ActivityCompat.shouldShowRequestPermissionRationale(
                                activity,
                                LOCAL_NETWORK_PERMISSION,
                            )
                        } ?: false
                        if (shouldOpenSystemSettingsForPermission(localNetworkDeniedOnce, showRationale)) {
                            openAppPermissionSettings(context)
                        } else {
                            retryPermissionLauncher.launch(LOCAL_NETWORK_PERMISSION)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                ) {
                    Icon(Icons.Rounded.Wifi, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Allow local network access")
                }
            }
        }
        notice?.let {
            Surface(color = Raised, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                Text(it, color = SoftWhite, modifier = Modifier.padding(14.dp))
            }
        }
        if (prompt == null) {
            Button(
                onClick = {
                    if (requiresLocalNetworkPermission() && !localNetworkGranted && !localNetworkPrompted) {
                        localNetworkPrompted = true
                        signInPermissionLauncher.launch(LOCAL_NETWORK_PERMISSION)
                    } else {
                        startSignIn()
                    }
                },
                enabled = !busy && origin.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Ink, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.AutoMirrored.Rounded.Login, null)
                }
                Spacer(Modifier.width(10.dp))
                Text(if (busy) "Waiting for approval…" else "Continue with browser")
            }
        } else {
            val issued = prompt!!
            Surface(color = Raised, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) {
                Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Approve this code", style = MaterialTheme.typography.titleMedium)
                    Text(
                        issued.userCode,
                        style = MaterialTheme.typography.headlineLarge,
                        color = Accent,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                try {
                                    clipboard.setClipEntry(
                                        ClipEntry(
                                            ClipData.newPlainText(
                                                "Melodee device code",
                                                issued.userCode,
                                            ),
                                        ),
                                    )
                                    notice = "Code copied."
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    notice = "Couldn't copy the code."
                                }
                            }
                        }) {
                            Icon(Icons.Rounded.ContentCopy, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Copy")
                        }
                        Button(onClick = { openInBrowser(context, approvalUri(issued)) }) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Open approval page")
                        }
                    }
                    Text(
                        "The code expires in a few minutes. Waiting for your approval…",
                        color = Muted, style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 14.dp),
                    )
                    TextButton(
                        onClick = {
                            vm.cancelSignIn()
                            prompt = null
                            busy = false
                            notice = "Sign-in cancelled."
                        },
                        modifier = Modifier.padding(top = 4.dp),
                    ) { Text("Cancel") }
                }
            }
        }
        if (onBack != null) {
            TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !busy) {
                Text("Not now")
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            "Melodee requires HTTPS. Cleartext is accepted only for debug loopback builds.",
            color = Muted, style = MaterialTheme.typography.labelSmall,
        )
    }
}

/** The server's approval page with the code pre-filled as a convenience. */
internal fun approvalUri(prompt: DeviceLoginPrompt): String {
    val base = prompt.verificationUri
    val separator = if ('?' in base) '&' else '?'
    return "$base${separator}userCode=${Uri.encode(prompt.userCode)}"
}

private fun openInBrowser(context: Context, url: String) {
    ignoreFailure {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
