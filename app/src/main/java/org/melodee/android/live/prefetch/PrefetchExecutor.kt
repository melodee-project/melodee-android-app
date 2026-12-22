package org.melodee.android.live.prefetch

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.melodee.android.live.api.ApiException
import org.melodee.android.live.auth.NotSignedInException
import org.melodee.android.live.auth.ReauthenticationRequiredException
import org.melodee.android.model.Track
import org.melodee.core.cache.CachedTrack
import org.melodee.core.cache.PlaybackContext
import org.melodee.core.cache.PrefetchPlanner
import org.melodee.core.cache.PrefetchPolicy
import org.melodee.core.cache.QueueTrack

data class PrefetchStatus(
    val active: Boolean = false,
    val plannedTrackIds: List<String> = emptyList(),
    val completedTrackIds: List<String> = emptyList(),
    val bytesFetched: Long = 0,
    val currentTrackId: String? = null,
    val budgetLimited: Boolean = false,
    val lastError: String? = null,
)

interface TrackDownloader {
    suspend fun cached(track: Track): CachedTrack?
    suspend fun download(track: Track, maxBytes: Long, onBytes: (Long) -> Unit): Long
}

/**
 * Turns planner output into bounded, cancellable work. It never fetches previous
 * tracks and never exceeds the hard byte budget; queue/account generation changes
 * cancel the old plan before it can commit more speculative bytes.
 *
 * Cache probes are restricted to the tracks the planner can inspect for this context.
 * Probing all 1,200 queue entries on every skip would itself make rapid skipping O(N).
 */
class PrefetchExecutor(
    private val scope: CoroutineScope,
    private val downloader: TrackDownloader,
    private val policy: PrefetchPolicy = PrefetchPolicy(),
    private val planner: PrefetchPlanner = PrefetchPlanner(),
) {
    private var job: Job? = null
    private var generation = 0L
    private var lastSignature: String? = null
    private val mutableState = MutableStateFlow(PrefetchStatus())
    val status: StateFlow<PrefetchStatus> = mutableState.asStateFlow()

    fun schedule(queue: List<Track>, currentIndex: Int, context: PlaybackContext) {
        if (queue.isEmpty() || currentIndex !in queue.indices) {
            cancel()
            return
        }
        val queueTracks = queue.map { QueueTrack(it.id, it.durationMs, it.estimatedBytes()) }
        val discoveryPolicy = policy.copy(maxCacheBytes = Long.MAX_VALUE)
        val discovery = planner.plan(
            queue = queueTracks,
            currentIndex = currentIndex,
            context = context,
            cached = emptyMap(),
            policy = discoveryPolicy,
        )
        val probeIds = LinkedHashSet<String>()
        if (context == PlaybackContext.ALBUM) {
            queue.forEach { probeIds += it.id }
        } else {
            probeIds += queue[currentIndex].id
            probeIds += discovery.fetchTrackIds
            val start = maxOf(0, currentIndex - policy.previousTracks)
            for (index in start until currentIndex) probeIds += queue[index].id
        }
        val signature = buildString {
            append(queue.size).append('#').append(currentIndex).append('#').append(context.name)
            probeIds.forEach { append('|').append(it) }
        }
        if (signature == lastSignature && job?.isActive == true) return
        lastSignature = signature
        job?.cancel()
        val planGeneration = ++generation
        job = scope.launch {
            mutableState.value = PrefetchStatus(active = true)
            val byId = queue.associateBy { it.id }
            val cached = buildMap {
                for (id in probeIds) {
                    val track = byId[id] ?: continue
                    downloader.cached(track)?.let { put(id, it) }
                }
            }
            val plan = planner.plan(
                queue = queueTracks,
                currentIndex = currentIndex,
                context = context,
                cached = cached,
                policy = policy,
            )
            mutableState.value = mutableState.value.copy(
                plannedTrackIds = plan.fetchTrackIds,
                currentTrackId = plan.currentTrackId,
                budgetLimited = plan.budgetLimited,
            )
            var bytes = 0L
            val completed = mutableListOf<String>()
            for (id in plan.fetchTrackIds) {
                if (planGeneration != generation || !isActive) break
                // Defensive: current playback streams through the shared cache and
                // must never have a second speculative CacheWriter on its key.
                if (id == plan.currentTrackId) continue
                val track = byId[id] ?: continue
                val remaining = policy.maxCacheBytes - bytes
                if (remaining <= 0) {
                    mutableState.value = mutableState.value.copy(budgetLimited = true)
                    break
                }
                try {
                    var downloaded = 0L
                    val fetched = downloader.download(track, remaining) { delta ->
                        downloaded += delta.coerceAtLeast(0)
                        mutableState.value = mutableState.value.copy(bytesFetched = bytes + downloaded)
                    }
                    bytes += fetched.coerceAtLeast(0)
                    completed += id
                    mutableState.value = mutableState.value.copy(
                        completedTrackIds = completed.toList(), bytesFetched = bytes,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (planGeneration != generation) break
                    mutableState.value = mutableState.value.copy(
                        lastError = error.javaClass.simpleName,
                    )
                    if (isFatalPrefetchFailure(error)) break
                    // One bad upcoming track must not abandon the rest of the window.
                }
            }
            mutableState.value = mutableState.value.copy(active = false, bytesFetched = bytes)
        }
    }

    fun cancel() {
        generation++
        job?.cancel()
        job = null
        mutableState.value = mutableState.value.copy(active = false)
    }

    fun statusSnapshot(): PrefetchStatus = mutableState.value

    /**
     * Authentication and offline errors apply to every remaining track. Per-track
     * HTTP/decode errors do not; the executor keeps trying the forward window.
     */
    private fun isFatalPrefetchFailure(error: Throwable): Boolean {
        val causes = ArrayList<Throwable>(4)
        var next: Throwable? = error
        while (next != null && causes.none { it === next }) {
            causes += next
            if (next is NotSignedInException || next is ReauthenticationRequiredException) return true
            if (next is ApiException && next.statusCode in setOf(401, 403)) return true
            if (next is UnknownHostException || next is ConnectException ||
                next is NoRouteToHostException || next is SocketException
            ) return true
            next = next.cause
        }
        return false
    }

    /**
     * The native API does not publish a bitrate, so only a live duration is known.
     * Unknown sizes fall back to the policy's conservative per-track reservation and
     * are corrected by the cache's real content length once a download completes.
     */
    private fun Track.estimatedBytes(): Long? = null
}
