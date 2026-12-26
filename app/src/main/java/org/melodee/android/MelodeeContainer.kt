package org.melodee.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.melodee.android.catalog.LiveMusicCatalog
import org.melodee.android.catalog.MusicCatalog
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.defaultApiClient
import org.melodee.android.live.auth.KeystoreSessionStore
import org.melodee.android.live.auth.LiveAccountStore
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.android.live.cache.AudioCache
import org.melodee.android.live.data.LiveQueueStore
import org.melodee.android.live.prefetch.Media3TrackDownloader
import org.melodee.android.live.prefetch.PrefetchExecutor
import org.melodee.android.live.report.PlayReporter
import org.melodee.android.live.report.PlaybackPresenceReporter
import org.melodee.core.cache.PrefetchPolicy

/**
 * One process-owned object graph. No Activity, screen or MediaController owns a
 * credential timer, HTTP client, audio cache or second player.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MelodeeContainer(private val app: MelodeeApplication) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val api: MelodeeApi = MelodeeApi(defaultApiClient())
    private val accountStore = LiveAccountStore(app)

    val accountFlow = accountStore.accountFlow

    private val sessionStore = KeystoreSessionStore(app)

    val sessionCleared = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val mutablePlayPolicy = MutableStateFlow(org.melodee.core.report.PlayReportingPolicy())
    /** Server-published play policy; conservative default until it is read. */
    val playPolicy = mutablePlayPolicy.asStateFlow()

    private val mutableServerInfo = MutableStateFlow(org.melodee.android.live.auth.ServerInfo())
    /** App-facing server/API versions, read from the authenticated capabilities call. */
    val serverInfo = mutableServerInfo.asStateFlow()
    private val serverInfoLock = Any()
    private var serverInfoRefresh: Deferred<org.melodee.android.live.auth.ServerPolicySnapshot>? = null

    private val mutableListenerStateRevision = MutableStateFlow(0L)
    /**
     * Monotonic signal for listener-state changes that can alter dynamic playlist
     * membership: local favorite/dislike/rating/pin mutations and server-confirmed
     * qualified plays. Count-bearing playlist rows must never outlive this signal.
     */
    val listenerStateRevision = mutableListenerStateRevision.asStateFlow()

    fun noteListenerStateChanged() {
        mutableListenerStateRevision.value += 1
    }

    val session: LiveSessionManager = LiveSessionManager(
        api = api,
        store = sessionStore,
        accountStore = accountStore,
        scope = appScope,
        allowInsecureLoopback = BuildConfig.DEBUG,
        onSessionCleared = {
            ignoreFailure { audioCache.clearAccountAudio() }
            ignoreFailure { queueStore.clearAll() }
            ignoreFailure { app.database.pendingPlayDao().clear() }
            ignoreFailure { liveCatalog.clearCaches() }
            mutableServerInfo.value = org.melodee.android.live.auth.ServerInfo()
            sessionCleared.tryEmit(Unit)
        },
    )

    val database get() = app.database
    val preferences get() = app.preferences

    val audioCache: AudioCache by lazy {
        AudioCache(
            app,
            session,
            api,
            allowInsecureLoopback = BuildConfig.DEBUG,
            supportsExplicitPresence = { mutableServerInfo.value.nativePlaybackPresence },
        )
    }

    val queueStore: LiveQueueStore by lazy { LiveQueueStore(app.database.queueSnapshotDao(), app.database.liveQueueDao()) }
    val liveCatalog: LiveMusicCatalog by lazy {
        LiveMusicCatalog(api, session, allowInsecureLoopback = BuildConfig.DEBUG)
    }
    val prefetchExecutor: PrefetchExecutor by lazy {
        PrefetchExecutor(
            appScope,
            Media3TrackDownloader(audioCache, session, allowInsecureLoopback = BuildConfig.DEBUG),
            PrefetchPolicy(),
        )
    }
    val playReporter: PlayReporter by lazy {
        PlayReporter(
            app.database.pendingPlayDao(),
            session,
            api,
            appScope,
            onQualifiedPlay = { noteListenerStateChanged() },
        )
    }

    val playbackPresenceReporter: PlaybackPresenceReporter by lazy {
        PlaybackPresenceReporter(
            api = api,
            session = session,
            scope = appScope,
            enabled = { mutableServerInfo.value.nativePlaybackPresence },
        )
    }

    init {
        // A device credential has no renewal contract, so this schedules nothing.
        // A rotating interactive credential arms exactly one rotation wait.
        session.renewIfNeeded()
        appScope.launch {
            session.authState.collect { state ->
                if (state == org.melodee.core.auth.AuthenticationState.READY) {
                    refreshServerInfo()
                    ignoreFailureSuspend { playReporter.flush() }
                }
            }
        }
    }

    /** Re-reads capabilities so About can show the connected server/API versions. */
    fun refreshServerInfo() {
        appScope.launch { refreshAndPublishServerInfo() }
    }

    /**
     * Capabilities for a feature that cannot safely choose a fallback without them.
     *
     * Start or join the one refresh in flight and wait no longer than [timeoutMillis].
     * A failure or timeout returns null; the caller must use a capability-independent
     * fallback instead of treating default `false` flags as a confirmed server contract.
     */
    suspend fun confirmServerInfo(
        timeoutMillis: Long = SERVER_INFO_TIMEOUT_MS,
    ): org.melodee.android.live.auth.ServerInfo? {
        val current = mutableServerInfo.value
        if (current.fetchedAtMillis > 0) return current
        return withTimeoutOrNull(timeoutMillis) { refreshAndPublishServerInfo() }
    }

    private suspend fun refreshAndPublishServerInfo(): org.melodee.android.live.auth.ServerInfo? {
        val accountBefore = session.currentAccount()?.let { "${it.serverId}|${it.accountId}" }
        val refresh = synchronized(serverInfoLock) {
            serverInfoRefresh?.takeIf { it.isActive } ?: appScope.async(start = CoroutineStart.LAZY) {
                session.refreshServerPolicy().getOrThrow()
            }.also { job ->
                serverInfoRefresh = job
                job.invokeOnCompletion {
                    synchronized(serverInfoLock) {
                        if (serverInfoRefresh === job) serverInfoRefresh = null
                    }
                }
                job.start()
            }
        }
        val snapshot = runCatching { refresh.await() }.getOrNull() ?: return null
        val accountAfter = session.currentAccount()?.let { "${it.serverId}|${it.accountId}" }
        if (accountAfter != accountBefore) return null
        mutablePlayPolicy.value = snapshot.playPolicy
        val info = org.melodee.android.live.auth.ServerInfo(
            apiVersion = snapshot.apiVersion,
            serverVersion = snapshot.serverVersion,
            fetchedAtMillis = System.currentTimeMillis(),
            trackContext = snapshot.trackContext,
            mixFilters = snapshot.mixFilters,
            communityRatings = snapshot.communityRatings,
            favoritesReleases = snapshot.favoritesReleases,
            accountAvatar = snapshot.accountAvatar,
            dynamicPlaylists = snapshot.dynamicPlaylists,
            playlistListCounts = snapshot.playlistListCounts,
            seededRandomPaging = snapshot.seededRandomPaging,
            nativePlaybackPresence = snapshot.nativePlaybackPresence,
            defaultPageSize = snapshot.defaultPageSize,
            maxPageSize = snapshot.maxPageSize,
        )
        mutableServerInfo.value = info
        return info
    }

    /** The app has no offline catalog: an authenticated account is mandatory. */
    suspend fun activeCatalog(): MusicCatalog {
        session.currentAccount() ?: throw org.melodee.android.live.auth.NotSignedInException()
        return liveCatalog
    }

    private companion object {
        const val SERVER_INFO_TIMEOUT_MS = 5_000L
    }
}