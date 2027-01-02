package org.melodee.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import org.melodee.android.LOCAL_NETWORK_PERMISSION
import org.melodee.android.hasLocalNetworkAccess
import org.melodee.android.model.Track
import org.melodee.android.requiresLocalNetworkPermission
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.*
import org.melodee.android.playback.PlayerViewModel

private data class Destination(val route: String, val label: String, val icon: ImageVector)
private val destinations = listOf(
    Destination("home", "Home", Icons.Rounded.Home),
    Destination("search", "Search", Icons.Rounded.Search),
    Destination("library", "Library", Icons.Rounded.LibraryMusic),
    Destination("settings", "Settings", Icons.Rounded.Settings),
)

@Composable
fun MelodeeApp(vm: PlayerViewModel = viewModel()) {
    val library by vm.library.collectAsStateWithLifecycle()
    if (!library.authChecked) {
        Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.foundation.Image(
                    painter = painterResource(org.melodee.android.R.drawable.melodee_logo),
                    contentDescription = null,
                    modifier = Modifier.size(72.dp),
                )
                CircularProgressIndicator(color = Accent, modifier = Modifier.padding(top = 24.dp))
                Text("Checking your session…", color = Muted, modifier = Modifier.padding(top = 14.dp))
            }
        }
        return
    }
    if (!library.signedIn) {
        Surface(Modifier.fillMaxSize(), color = Ink, contentColor = SoftWhite) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                ConnectionScreen(vm)
            }
        }
        return
    }
    AuthenticatedMelodeeApp(vm)
}

@Composable
private fun AuthenticatedMelodeeApp(vm: PlayerViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var promptedLocalNetwork by rememberSaveable { mutableStateOf(false) }
    var hadLocalNetworkAccess by remember { mutableStateOf(hasLocalNetworkAccess(context)) }
    val localNetworkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            hadLocalNetworkAccess = true
            vm.refresh()
        }
    }
    LaunchedEffect(Unit) {
        if (requiresLocalNetworkPermission() && !hadLocalNetworkAccess && !promptedLocalNetwork) {
            promptedLocalNetwork = true
            localNetworkLauncher.launch(LOCAL_NETWORK_PERMISSION)
        }
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && requiresLocalNetworkPermission()) {
                val nowGranted = hasLocalNetworkAccess(context)
                if (nowGranted && !hadLocalNetworkAccess) {
                    hadLocalNetworkAccess = true
                    vm.refresh()
                } else {
                    hadLocalNetworkAccess = nowGranted
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val nav = rememberNavController()
    // A destination listener is the single source for the selected tab. The
    // back-stack entry state can lag behind a pop/replace, which previously left
    // Settings highlighted after the Home tab was tapped.
    var currentRoute by remember(nav) { mutableStateOf(nav.currentDestination?.route) }
    DisposableEffect(nav) {
        val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
            currentRoute = destination.route
        }
        nav.addOnDestinationChangedListener(listener)
        onDispose { nav.removeOnDestinationChangedListener(listener) }
    }
    val route = currentRoute ?: "home"
    val playback by vm.state.collectAsStateWithLifecycle()
    val library by vm.library.collectAsStateWithLifecycle()
    val preferences by vm.settings.collectAsStateWithLifecycle()
    val fullPlayer = route == "player" || route == "queue"
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(playback.error) {
        playback.error?.let { snackbar.showSnackbar(it); vm.clearError() }
    }
    fun navigate(destination: String) {
        nav.navigate(destination) { launchSingleTop = true }
    }

    /**
     * One tab-switch contract for the bottom bar and the Home account shortcut.
     *
     * Settings can be opened from both places; using one navigation pattern is
     * essential because Navigation's save/restore state is keyed by destination.
     * Mixing a plain navigate (account icon) with popUpTo/restoreState (bottom
     * bar) restored Settings on top of Home and made the Home tap appear dead.
     */
    fun selectTab(destination: String) {
        // A tab tap always lands on that tab's root. If the root is already in
        // the back stack (Home is the start destination; another tab may have a
        // detail on top), pop back to it instead of letting restoreState bring the
        // previous detail/settings entry back to the front.
        if (nav.popBackStack(destination, inclusive = false)) return
        nav.navigate(destination) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    var actionTrack by remember { mutableStateOf<Track?>(null) }
    LaunchedEffect(playback.current?.id) {
        playback.current?.let(vm::requestTrackContext)
    }
    CompositionLocalProvider(
        LocalTrackActions provides { actionTrack = it },
        LocalListenerIndex provides library.listenerIndex,
        LocalTrackContextRequest provides vm::requestTrackContext,
        LocalTrackContexts provides library.trackContexts,
    ) {
    Scaffold(
        containerColor = Ink,
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!fullPlayer) {
                Column(Modifier.fillMaxWidth()) {
                    MiniPlayer(playback, { navigate("player") }, vm::togglePlay, vm::next)
                    NavigationBar(containerColor = Ink, tonalElevation = 0.dp) {
                        destinations.forEach { item ->
                            NavigationBarItem(
                                selected = isTopLevelTabSelected(item.route, route),
                                onClick = { selectTab(item.route) },
                                icon = { Icon(item.icon, item.label) },
                                label = { Text(item.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Accent, selectedTextColor = Accent,
                                    indicatorColor = Color(0xFF30213F), unselectedIconColor = Muted,
                                    unselectedTextColor = Muted,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(navController = nav, startDestination = "home",
            modifier = Modifier.fillMaxSize().padding(padding)) {
            composable("home") {
                HomeScreen(vm, playback, library, { navigate("album/$it") }, { navigate("playlist/$it") },
                    { selectTab("settings") }, { selectTab("library") })
            }
            composable("search") {
                SearchScreen(vm, playback, library, { navigate("album/$it") }) { navigate("artist/$it") }
            }
            composable("library") {
                LibraryScreen(vm, playback, library,
                    { navigate("album/$it") }, { navigate("playlist/$it") }, { navigate("artist/$it") })
            }
            composable("settings") {
                SettingsScreen(vm, preferences, library, { navigate("connect") })
            }
            composable("connect") { ConnectionScreen(vm) { nav.popBackStack() } }
            composable("album/{id}") { entry ->
                CollectionScreen(vm, playback, library, entry.arguments?.getString("id").orEmpty(), false) { nav.popBackStack() }
            }
            composable("playlist/{id}") { entry ->
                CollectionScreen(vm, playback, library, entry.arguments?.getString("id").orEmpty(), true) { nav.popBackStack() }
            }
            composable("artist/{id}") { entry ->
                ArtistScreen(vm, playback, library, entry.arguments?.getString("id").orEmpty(),
                    { nav.popBackStack() }, { navigate("album/$it") }, { navigate("artist/$it") })
            }
            composable("player") {
                NowPlayingScreen(
                    vm, playback,
                    { nav.popBackStack() }, { navigate("queue") },
                )
            }
            composable("queue") { QueueScreen(vm, playback) { nav.popBackStack() } }
        }
    }
    }
    actionTrack?.let { track ->
        TrackActionsDialog(vm, library, track) { actionTrack = null }
    }
}

/** Detail routes reached from Library keep the Library tab selected. */
internal fun isLibraryContext(route: String): Boolean =
    route == "library" || route.startsWith("album") ||
        route.startsWith("playlist") || route.startsWith("artist")

/** The one selection rule shared by the bottom bar and its regression tests. */
internal fun isTopLevelTabSelected(tabRoute: String, currentRoute: String): Boolean =
    tabRoute == currentRoute || (tabRoute == "library" && isLibraryContext(currentRoute))
