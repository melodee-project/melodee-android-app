package org.melodee.android.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import androidx.media3.session.SessionCommands
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.melodee.android.MainActivity
import org.melodee.android.MelodeeApplication
import org.melodee.android.BuildConfig
import org.melodee.android.catalog.LiveMediaItems
import org.melodee.android.catalog.LiveMusicCatalog
import org.melodee.android.catalog.MusicCatalog
import org.melodee.android.catalog.VoicePlaybackResolver
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.cache.StreamIdentity
import org.melodee.android.live.catalog.streamIdentity
import org.melodee.android.model.PlaybackSnapshot
import org.melodee.android.model.QueueContext
import org.melodee.android.model.QueueEntry
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.Track
import org.melodee.core.auth.AccountScope
import org.melodee.core.cache.PlaybackContext
import org.melodee.core.mix.ShuffleMixPolicy
import org.melodee.core.report.PlayEventFactory
import org.melodee.core.report.PlaySessionTracker
import org.melodee.core.voice.VoiceQuery

/** The sole player owner. The Activity, car host and notification are session clients. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val app get() = application as MelodeeApplication
    private val container get() = app.container
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val bookmarkMutex = Mutex()
    private val initialStateReady = CompletableDeferred<Unit>()
    private lateinit var player: ExoPlayer
    private var session: MediaLibrarySession? = null
    private var rememberPosition = false
    private var cachedCatalog: MusicCatalog? = null
    private var accountScope: AccountScope? = null
    private var queueContext = QueueContext.MANUAL
    private var queueContextId: String? = null
    private var queueMix: ShuffleMixState? = null
    private var mixJob: Job? = null
    private var mixGeneration = 0L
    private var mixRetryAttempt = 0
    private var mixRetryAtMillis = 0L

    private var playTracker = PlaySessionTracker()
    private val playEventFactory = PlayEventFactory()
    private var playPostedForItem = false

    private var presencePlaybackId: String? = null
    private var presenceTrackId: String? = null
    private var presenceThresholdReported = false

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(container.audioCache.mediaSourceFactory)
            .build().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                    true,
                )
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_LOCAL)
            }
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()

        scope.launch {
            try {
                val settings = app.preferences.settings.first()
                rememberPosition = settings.rememberPosition
                player.setHandleAudioBecomingNoisy(settings.pauseOnDisconnect)
                catalog()
                val account = container.session.currentAccount()
                accountScope = account?.let { AccountScope(it.serverId, it.accountId) }
                val saved = bookmarkMutex.withLock {
                    if (!rememberPosition) {
                        app.database.playbackDao().clear()
                        accountScope?.let { container.queueStore.clear(it) }
                        null
                    } else {
                        accountScope?.let { container.queueStore.load(it) }
                    }
                }
                if (saved != null && player.mediaItemCount == 0) restoreLive(saved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Log.w("MelodeePlayback", "Playback state could not be restored")
            } finally {
                initialStateReady.complete(Unit)
            }
            try {
                app.preferences.settings.collect { settings ->
                    rememberPosition = settings.rememberPosition
                    player.setHandleAudioBecomingNoisy(settings.pauseOnDisconnect)
                    if (!rememberPosition) bookmarkMutex.withLock {
                        app.database.playbackDao().clear()
                        accountScope?.let { container.queueStore.clear(it) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Log.w("MelodeePlayback", "Playback preferences could not be observed")
            }
        }
        scope.launch {
            initialStateReady.await()
            while (isActive) {
                delay(2_000)
                saveBookmark()
            }
        }
        // Play reporting is independent of the UI: it samples the authoritative
        // player and posts one event per completed listen.
        scope.launch {
            while (isActive) {
                delay(1_000)
                samplePlayback()
                maybeExtendShuffleMix()
            }
        }
        scope.launch {
            container.sessionCleared.collect {
                clearPresence()
                setQueueMix(null)
                cachedCatalog = null
                accountScope = null
                playTracker.cancel()
                container.prefetchExecutor.cancel()
                player.stop()
                player.clearMediaItems()
            }
        }
        scope.launch {
            var previous: String? = null
            container.accountFlow.distinctUntilChanged().collect { account ->
                val current = account?.let { "${it.serverId}|${it.accountId}" }
                if (previous != current) {
                    clearPresence()
                    setQueueMix(null)
                    container.prefetchExecutor.cancel()
                    cachedCatalog = null
                    accountScope = null
                    playTracker.cancel()
                    // Do not let a non-live queue survive a transition into a live account.
                    if (current != null && player.mediaItemCount > 0 &&
                        (0 until player.mediaItemCount).any {
                            !player.getMediaItemAt(it).mediaId.startsWith("live:")
                        }
                    ) {
                        player.stop()
                        player.clearMediaItems()
                    }
                }
                previous = current
            }
        }
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (initialStateReady.isCompleted && events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                    )
                ) {
                    scope.launch { saveBookmark() }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    schedulePrefetch()
                    startTrackIfNeeded()
                    reportPresence()
                    maybeExtendShuffleMix()
                } else {
                    container.prefetchExecutor.cancel()
                    samplePlayback()
                    if (!player.playWhenReady) reportPresence()
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                finishCurrentPlay(endedNaturally = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                startTrackIfNeeded()
                schedulePrefetch()
                maybeExtendShuffleMix()
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (player.mediaItemCount == 0) {
                    finishCurrentPlay(endedNaturally = false)
                    setQueueMix(null)
                }
                schedulePrefetch()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                ) {
                    reportPresence()
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                schedulePrefetch()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    finishCurrentPlay(endedNaturally = true)
                }
            }
        })
    }

    // -- Play reporting ---------------------------------------------------

    private fun currentTrack(): Track? =
        player.currentMediaItem?.let { LiveMediaItems.trackFrom(it) }

    private fun startTrackIfNeeded() {
        if (!playTracker.isActive()) {
            val track = currentTrack() ?: return
            // Rebuild the tracker with the policy the server published, so a policy
            // revision change takes effect without a restart.
            playTracker = PlaySessionTracker(container.playPolicy.value)
            playTracker.start(
                trackId = track.id,
                durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: track.durationMs,
                nowMillis = System.currentTimeMillis(),
                positionMs = player.currentPosition.coerceAtLeast(0),
            )
            playPostedForItem = false
            presencePlaybackId = java.util.UUID.randomUUID().toString()
            presenceTrackId = track.id
            presenceThresholdReported = false
            reportPresence()
        }
    }

    private fun reportPresence() {
        if (!container.serverInfo.value.nativePlaybackPresence) return
        if (player.playbackState == Player.STATE_ENDED && !playTracker.isActive()) return
        val trackId = presenceTrackId ?: return
        val occurrence = presencePlaybackId ?: return
        val account = accountScope ?: return
        if (playTracker.currentTrackId != trackId) return
        container.playbackPresenceReporter.update(
            account = account,
            trackId = trackId,
            playbackId = occurrence,
            positionMs = player.currentPosition.coerceAtLeast(0),
            playedMs = playTracker.accumulatedMs,
            playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
        )
        if (playTracker.hasReachedThreshold()) presenceThresholdReported = true
    }

    private fun maybeReportPresenceThreshold() {
        if (presenceThresholdReported) return
        if (!playTracker.isActive() || playTracker.currentTrackId != presenceTrackId) return
        if (playTracker.hasReachedThreshold()) reportPresence()
    }

    private fun clearPresence() {
        val account = accountScope
        val trackId = presenceTrackId
        val occurrence = presencePlaybackId
        presencePlaybackId = null
        presenceTrackId = null
        presenceThresholdReported = false
        if (account != null && trackId != null && occurrence != null) {
            container.playbackPresenceReporter.clear(account, trackId, occurrence)
        }
    }

    private fun samplePlayback() {
        val track = currentTrack() ?: return
        if (!playTracker.isActive() || playTracker.currentTrackId != track.id) {
            startTrackIfNeeded()
        }
        playTracker.tick(
            positionMs = player.currentPosition.coerceAtLeast(0),
            isPlaying = player.isPlaying && player.playbackState == Player.STATE_READY,
            nowMillis = System.currentTimeMillis(),
        )
        maybeReportPresenceThreshold()
    }

    /**
     * The playback service is the sole owner of Shuffle Mix continuation. Earlier
     * pages remain playable while a later page is fetched; no UI timer participates.
     */
    private fun maybeExtendShuffleMix() {
        val mix = queueMix ?: return
        if (!player.isPlaying) return
        val effectiveIndex = effectiveQueueIndex() ?: return
        if (!ShuffleMixPolicy.shouldExtend(
                itemCount = player.mediaItemCount,
                effectiveIndex = effectiveIndex,
                repeatActive = player.repeatMode != Player.REPEAT_MODE_OFF,
                exhausted = mix.nextCursor == null,
                inFlight = mixJob?.isActive == true,
                nowMillis = System.currentTimeMillis(),
                retryAtMillis = mixRetryAtMillis,
            )
        ) {
            return
        }
        val cursor = mix.nextCursor ?: return
        val generation = mixGeneration
        val job = scope.launch {
            try {
                val selected = catalog()
                if (generation != mixGeneration) return@launch
                val page = selected.shuffleMixPage(
                    org.melodee.android.model.ShuffleMix(mix.source, mix.minRating),
                    mix.seed,
                    cursor,
                    100,
                )
                if (generation != mixGeneration) return@launch
                val added = appendShufflePage(selected, page, generation)
                if (generation != mixGeneration) return@launch
                // A cursor that does not advance after a request would ask for the
                // same page forever; treat that as the end rather than spin.
                val next = page.nextCursor.takeUnless { it == cursor }
                queueMix = mix.copy(nextCursor = next)
                mixRetryAttempt = 0
                mixRetryAtMillis = 0
                if (added > 0 || next != null) saveBookmark()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == mixGeneration) {
                    mixRetryAttempt = (mixRetryAttempt + 1).coerceAtMost(4)
                    mixRetryAtMillis = System.currentTimeMillis() +
                        ShuffleMixPolicy.retryDelayMillis(mixRetryAttempt - 1)
                }
            } finally {
                if (generation == mixGeneration) mixJob = null
            }
        }
        mixJob = job
    }

    private suspend fun appendShufflePage(
        selected: MusicCatalog,
        page: org.melodee.android.model.Page<Track>,
        generation: Long,
    ): Int {
        if (page.items.isEmpty()) return 0
        val known = HashSet<String>()
        for (index in 0 until player.mediaItemCount) {
            LiveMediaItems.trackFrom(player.getMediaItemAt(index))?.let { known += it.id }
        }
        val unique = page.items.filter { known.add(it.id) }
        if (unique.isEmpty()) return 0
        val items = selected.mediaItemsFor(unique)
            .map { LiveMediaItems.withQueueContext(it, queueContext, queueContextId) }
        if (items.isEmpty() || generation != mixGeneration) return 0
        player.addMediaItems(items)
        return items.size
    }

    private fun effectiveQueueIndex(): Int? {
        if (!player.shuffleModeEnabled) {
            return player.currentMediaItemIndex.takeIf { it in 0 until player.mediaItemCount }
        }
        val order = actualOrder()
        if (order.size != player.mediaItemCount) return null
        return order.indexOf(player.currentMediaItemIndex).takeIf { it >= 0 }
    }

    private fun setQueueMix(mix: ShuffleMixState?) {
        mixGeneration += 1
        mixJob?.cancel()
        mixJob = null
        queueMix = mix
        mixRetryAttempt = 0
        mixRetryAtMillis = 0
    }

    /**
     * Emits at most one reported play per track occurrence, and only when the local
     * policy says the listen qualifies. The server re-qualifies the event.
     */
    private fun finishCurrentPlay(endedNaturally: Boolean) {
        if (!playTracker.isActive() || playPostedForItem) {
            clearPresence()
            playTracker.cancel()
            return
        }
        val currentTrackId = currentTrack()?.id
        // onMediaItemTransition runs after the player has already moved to the new
        // item. Sampling then would credit the new track's position to the finished one.
        if (shouldSampleOnFinish(currentTrackId, playTracker.currentTrackId)) {
            samplePlayback()
        }
        clearPresence()
        val event = playTracker.finish(
            endedNaturally = endedNaturally,
            nowMillis = System.currentTimeMillis(),
            factory = playEventFactory,
        )
        // The tracker, not the player, owns the finished identity: on a transition the
        // player already points at the next item and may even be empty.
        if (event != null) {
            playPostedForItem = true
            val knownAccount = accountScope
            if (knownAccount != null) {
                // The outbox write is owned by the app scope, so it still completes
                // when this service is being destroyed.
                container.playReporter.enqueueAndFlush(knownAccount, event)
            } else {
                scope.launch {
                    val account = container.session.currentAccount()?.let {
                        AccountScope(it.serverId, it.accountId).also { value -> accountScope = value }
                    }
                    if (account != null) container.playReporter.enqueueAndFlush(account, event)
                }
            }
        }
    }

    private fun schedulePrefetch() {
        val catalog = cachedCatalog ?: return
        if (!player.isPlaying || player.mediaItemCount == 0) {
            container.prefetchExecutor.cancel()
            return
        }
        val queue = orderedPrefetchQueue(
            itemCount = player.mediaItemCount,
            currentIndex = player.currentMediaItemIndex,
            shuffleModeEnabled = player.shuffleModeEnabled,
            shuffledOrder = if (player.shuffleModeEnabled) actualOrder() else emptyList(),
            trackAt = { index -> catalog.trackFromMediaItem(player.getMediaItemAt(index)) },
        )
        if (queue == null) {
            container.prefetchExecutor.cancel()
            return
        }
        val context = when (queueContext) {
            QueueContext.ALBUM -> PlaybackContext.ALBUM
            QueueContext.PLAYLIST -> PlaybackContext.PLAYLIST
            QueueContext.ARTIST -> PlaybackContext.ARTIST
            QueueContext.RADIO -> PlaybackContext.RADIO
            QueueContext.MANUAL -> PlaybackContext.MANUAL
        }
        container.prefetchExecutor.schedule(queue.tracks, queue.currentIndex, context)
    }

    private suspend fun catalog(): MusicCatalog {
        cachedCatalog?.let { return it }
        val selected = container.activeCatalog()
        cachedCatalog = selected
        accountScope = container.session.currentAccount()?.let { AccountScope(it.serverId, it.accountId) }
        return selected
    }

    private suspend fun saveBookmark() {
        try {
            bookmarkMutex.withLock {
                // Capture after locking so an old save cannot overwrite a newer queue
                // or a preference-driven clear.
                if (!rememberPosition) return@withLock
                if (accountScope == null && container.session.currentAccount() == null) return@withLock
                val catalog = cachedCatalog ?: catalog()
                if (player.mediaItemCount == 0) {
                    app.database.playbackDao().clear()
                    accountScope?.let { container.queueStore.clear(it) }
                    return@withLock
                }
                saveLiveSnapshot()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Log.w("MelodeePlayback", "Playback state could not be saved")
        }
    }

    private suspend fun saveLiveSnapshot() {
        val account = accountScope ?: container.session.currentAccount()?.let {
            AccountScope(it.serverId, it.accountId).also { value -> accountScope = value }
        } ?: return
        val entries = (0 until player.mediaItemCount).mapNotNull { index ->
            val item = player.getMediaItemAt(index)
            val track = LiveMediaItems.trackFrom(item) ?: return@mapNotNull null
            QueueEntry(entryId = "$index:${item.mediaId}", track = track)
        }
        if (entries.isEmpty()) {
            container.queueStore.clear(account)
            return
        }
        container.queueStore.save(
            account,
            PlaybackSnapshot(
                entries = entries,
                currentIndex = player.currentMediaItemIndex.coerceAtLeast(0),
                positionMs = player.currentPosition.coerceAtLeast(0),
                shuffle = player.shuffleModeEnabled,
                repeatMode = player.repeatMode,
                shuffleOrder = actualOrder(),
                context = queueContext,
                contextId = queueContextId,
                mix = queueMix,
            ),
        )
    }

    private fun actualOrder(): List<Int> {
        val order = mutableListOf<Int>()
        val visited = mutableSetOf<Int>()
        val timeline = player.currentTimeline
        var index = timeline.getFirstWindowIndex(true)
        while (index != C.INDEX_UNSET && order.size < player.mediaItemCount && visited.add(index)) {
            order += index
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, true)
        }
        return order
    }

    private suspend fun restoreLive(saved: PlaybackSnapshot) {
        val items = saved.entries.mapNotNull { entry ->
            identityFor(entry.track)?.let { LiveMediaItems.mediaItem(entry.track, it) }
        }
        if (items.isEmpty()) return
        val index = saved.currentIndex.coerceIn(items.indices)
        player.setMediaItems(items, index, saved.positionMs.coerceAtLeast(0))
        restoreModes(saved.shuffle, saved.repeatMode, saved.shuffleOrder, items.size)
        queueContext = saved.context
        queueContextId = saved.contextId
        setQueueMix(saved.mix)
        player.prepare()
    }

    private fun restoreModes(shuffle: Boolean, repeatMode: Int, shuffleOrder: List<Int>, itemCount: Int) {
        if (player.mediaItemCount == itemCount && shuffleOrder.size == itemCount &&
            shuffleOrder.toSet() == (0 until itemCount).toSet()
        ) {
            player.setShuffleOrder(DefaultShuffleOrder(shuffleOrder.toIntArray(), 0L))
        }
        player.shuffleModeEnabled = shuffle
        player.repeatMode = repeatMode.takeIf {
            it in setOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL)
        } ?: Player.REPEAT_MODE_OFF
    }

    private suspend fun identityFor(track: Track): StreamIdentity? {
        val account = accountScope ?: container.session.currentAccount()?.let {
            AccountScope(it.serverId, it.accountId).also { value -> accountScope = value }
        } ?: return null
        val origin = OriginPolicy.normalize(account.serverId, BuildConfig.DEBUG).getOrNull() ?: return null
        return streamIdentity(track, account, origin.id)
    }

    /**
     * The authoritative queue a fresh controller should see.
     *
     * This is shared by `onPlaybackResumption` and an empty voice request
     * ("play music on Melodee"): both must resume the same queue rather than
     * inventing a different one.
     */
    private suspend fun resumeMediaItems(): MediaSession.MediaItemsWithStartPosition? {
        initialStateReady.await()
        if (player.mediaItemCount > 0) {
            val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
            return MediaSession.MediaItemsWithStartPosition(
                items,
                player.currentMediaItemIndex.coerceAtLeast(0),
                player.currentPosition.coerceAtLeast(0),
            )
        }
        val selected = catalog()
        val account = accountScope ?: container.session.currentAccount()?.let {
            AccountScope(it.serverId, it.accountId).also { value -> accountScope = value }
        }
        val saved = account?.let { container.queueStore.load(it) }
        if (saved != null) {
            player.shuffleModeEnabled = saved.shuffle
            player.repeatMode = saved.repeatMode
            queueContext = saved.context
            queueContextId = saved.contextId
            setQueueMix(saved.mix)
            val items = saved.entries.mapNotNull { entry ->
                identityFor(entry.track)?.let { LiveMediaItems.mediaItem(entry.track, it) }
            }
            if (items.isNotEmpty()) {
                return MediaSession.MediaItemsWithStartPosition(
                    items,
                    saved.currentIndex.coerceIn(items.indices),
                    saved.positionMs.coerceAtLeast(0),
                )
            }
        }
        val fallbackTracks = try {
            val album = selected.home().recentAlbums.firstOrNull()
            if (album != null) selected.albumTracks(album.id) else emptyList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        val items = selected.mediaItemsFor(fallbackTracks)
        return if (items.isEmpty()) {
            null
        } else {
            MediaSession.MediaItemsWithStartPosition(items, 0, 0)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onDestroy() {
        finishCurrentPlay(endedNaturally = false)
        scope.cancel()
        session?.release()
        session = null
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            if (controller.uid != Process.myUid() && !controller.isTrusted &&
                !session.isMediaNotificationController(controller) &&
                !VoiceControllerPolicy.isKnownVoiceController(controller)
            ) {
                return MediaSession.ConnectionResult.reject()
            }
            if (!controller.isTrusted && VoiceControllerPolicy.isKnownVoiceController(controller) &&
                controller.uid != Process.myUid()
            ) {
                // A voice assistant needs playback commands to fulfill a search, but
                // not library browsing. Library commands remain available only to
                // trusted hosts. The service still resolves every requested media id
                // against the authenticated catalog and never plays an external URI.
                return MediaSession.ConnectionResult.accept(
                    SessionCommands.EMPTY,
                    Player.Commands.Builder().addAllCommands().build(),
                )
            }
            return super.onConnect(session, controller)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val styles = Bundle().apply {
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            }
            val rootParams = LibraryParams.Builder().setExtras(styles).build()
            return future { LibraryResult.ofItem(catalog().root(), rootParams) }
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
            val selected = catalog()
            if (selected.item(parentId) == null) {
                LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            } else {
                LibraryResult.ofItemList(selected.children(parentId, page, pageSize), params)
            }
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = future {
            catalog().item(mediaId)?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = future {
            val count = catalog().searchCount(query)
            session.notifySearchResultChanged(browser, query, count, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
            LibraryResult.ofItemList(catalog().search(query, page, pageSize), params)
        }

        override fun onAddMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = future {
            resolveItems(catalog(), mediaItems)
        }

        override fun onSetMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
            val selected = catalog()
            val voiceItem = mediaItems.singleOrNull()
                ?.takeIf { it.requestMetadata.searchQuery != null }
            if (voiceItem != null) {
                val query = VoiceQuery.fromSearch(
                    voiceItem.requestMetadata.searchQuery,
                    voiceItem.requestMetadata.extras.voiceExtras(),
                )
                if (query.isEmpty) {
                    resumeMediaItems()?.let { return@future it }
                    throw IllegalArgumentException("No matching media")
                }
                val playback = VoicePlaybackResolver(selected).resolve(query)
                    ?: throw IllegalArgumentException("No matching media")
                queueContext = playback.context
                queueContextId = playback.contextId
                setQueueMix(null)
                return@future MediaSession.MediaItemsWithStartPosition(
                    playback.items,
                    playback.startIndex,
                    0,
                )
            }
            val candidate = mediaItems.singleOrNull()
            val single = candidate?.takeIf { it.requestMetadata.searchQuery == null }
            val expanded = if (controller.uid != Process.myUid() && single != null) {
                // Auto selects one row from an album/song list. The row already carries
                // its album id, so expand without another detail request; that request
                // can race sign-in/session restoration and leave a one-track queue.
                selected.expandSelectionFor(single)
            } else {
                null
            }
            if (single != null && !expanded.isNullOrEmpty()) {
                queueContextId = single.mediaId
                queueContext = when {
                    single.mediaId.contains("playlist") -> QueueContext.PLAYLIST
                    single.mediaId.contains("artist") -> QueueContext.ARTIST
                    else -> QueueContext.ALBUM
                }
                val items = selected.mediaItems(expanded)
                if (items.isNotEmpty()) {
                    setQueueMix(null)
                    val selectedId = single.mediaId.removePrefix(LiveMusicCatalog.TRACK_PREFIX)
                    val index = expanded.indexOf(selectedId).takeIf { it >= 0 } ?: 0
                    return@future MediaSession.MediaItemsWithStartPosition(
                        items, index, normalizedPosition(startPositionMs),
                    )
                }
            }
            val resolved = resolveItems(selected, mediaItems)
            if (resolved.isEmpty() && mediaItems.isNotEmpty()) {
                throw IllegalArgumentException("No matching media")
            }
            val index = if (resolved.isEmpty()) 0 else startIndex.coerceIn(resolved.indices)
            if (expanded == null) {
                val selection = queueContextSelection(resolved)
                queueContext = selection.context
                queueContextId = selection.contextId
                setQueueMix(resolved.asSequence().mapNotNull(LiveMediaItems::shuffleMixState).firstOrNull())
            } else {
                queueContext = QueueContext.MANUAL
                queueContextId = null
                setQueueMix(null)
            }
            MediaSession.MediaItemsWithStartPosition(resolved, index, normalizedPosition(startPositionMs))
        }

        // Media3 1.11 added the isForPlayback overload and deprecated the two-argument
        // method. Both requests restore the same full queue, so metadata-only resumption
        // (isForPlayback = false) reports the queue the user will actually resume.
        override fun onPlaybackResumption(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
            resumeMediaItems() ?: MediaSession.MediaItemsWithStartPosition(
                emptyList(), 0, 0,
            )
        }

        private fun normalizedPosition(position: Long) = if (position == C.TIME_UNSET) 0L else position.coerceAtLeast(0)

        private suspend fun resolveItems(catalog: MusicCatalog, items: List<MediaItem>): List<MediaItem> =
            items.flatMap { item ->
                val query = item.requestMetadata.searchQuery
                val resolved = when {
                    query != null -> {
                        val voice = VoiceQuery.fromSearch(
                            query,
                            item.requestMetadata.extras.voiceExtras(),
                        )
                        VoicePlaybackResolver(catalog).resolve(voice)?.items.orEmpty()
                    }
                    item.mediaId.startsWith(LiveMusicCatalog.TRACK_PREFIX) ->
                        catalog.mediaItems(listOf(item.mediaId.removePrefix(LiveMusicCatalog.TRACK_PREFIX)))
                    item.mediaId.startsWith(LiveMusicCatalog.ALBUM_PREFIX) ||
                        item.mediaId.startsWith(LiveMusicCatalog.PLAYLIST_PREFIX) ||
                        item.mediaId == LiveMusicCatalog.FAVORITES -> {
                        catalog.expandSelection(item.mediaId)?.let { catalog.mediaItems(it) }.orEmpty()
                    }
                    else -> catalog.mediaItems(listOf(item.mediaId))
                }
                // Resolution rebuilds metadata from ids; keep the queue context the
                // phone attached so the session can apply album/playlist prefetch.
                resolved.map { LiveMediaItems.carryQueueContext(item, it) }
            }

        private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
            val result = SettableFuture.create<T>()
            val job = scope.launch {
                try {
                    result.set(block())
                } catch (cancelled: CancellationException) {
                    result.cancel(false)
                    throw cancelled
                } catch (error: Exception) {
                    result.setException(error)
                }
            }
            job.invokeOnCompletion { if (it != null && !result.isDone) result.cancel(false) }
            result.addListener({ if (result.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
            return result
        }
    }
}

/** Tracks in the order the player will actually traverse them, plus that current position. */
internal data class OrderedPrefetchQueue(val tracks: List<Track>, val currentIndex: Int)

/**
 * Rebuilds the prefetch queue from the player's authoritative traversal order.
 *
 * With shuffle enabled [shuffledOrder] must be `Player`'s actual window order; the
 * player's media-item index is meaningless to [org.melodee.core.cache.PrefetchPlanner]
 * until it is translated into that order. Returns `null` when the order is incomplete
 * so prefetch never falls back to an incorrect (unshuffled) sequence.
 */
internal fun orderedPrefetchQueue(
    itemCount: Int,
    currentIndex: Int,
    shuffleModeEnabled: Boolean,
    shuffledOrder: List<Int>,
    trackAt: (Int) -> Track?,
): OrderedPrefetchQueue? {
    if (itemCount <= 0) return null
    val order = if (shuffleModeEnabled) {
        shuffledOrder.filter { it in 0 until itemCount }.distinct()
    } else {
        (0 until itemCount).toList()
    }
    if (order.size != itemCount) return null
    val tracks = order.map { index -> trackAt(index) ?: return null }
    val orderedCurrent = order.indexOf(currentIndex)
    if (orderedCurrent < 0) return null
    return OrderedPrefetchQueue(tracks, orderedCurrent)
}

/**
 * A finish may sample only when the player still points at the tracked item.
 * During a natural/automatic transition it already points at the next item, and
 * the completed listen is carried by [PlaySessionTracker.finish] instead.
 */
internal fun shouldSampleOnFinish(currentTrackId: String?, trackedTrackId: String?): Boolean =
    currentTrackId != null && currentTrackId == trackedTrackId

internal data class QueueContextSelection(val context: QueueContext, val contextId: String?)

/**
 * Converts Media3's request metadata extras into the string map the pure voice
 * policy consumes. Media3 carries the original `onPlayFromSearch` Bundle here,
 * including the Assistant's `EXTRA_MEDIA_*` slots.
 */
internal fun Bundle?.voiceExtras(): Map<String, String?> =
    this?.let { bundle ->
        bundle.keySet().associateWith { key ->
            runCatching { bundle.getString(key) }.getOrNull()
        }
    }.orEmpty()

/**
 * Reads the queue context carried by phone-supplied media items. Items without the
 * metadata (older Auto selections and manual queues) fall back to MANUAL.
 */
internal fun queueContextSelection(items: List<MediaItem>): QueueContextSelection {
    val item = items.firstOrNull { LiveMediaItems.queueContext(it) != null }
        ?: return QueueContextSelection(QueueContext.MANUAL, null)
    return QueueContextSelection(
        context = LiveMediaItems.queueContext(item) ?: QueueContext.MANUAL,
        contextId = LiveMediaItems.queueContextId(item),
    )
}
