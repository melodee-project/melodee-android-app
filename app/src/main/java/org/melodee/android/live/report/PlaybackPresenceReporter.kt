package org.melodee.android.live.report

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.melodee.android.ignoreFailureSuspend
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.PlaybackPresenceRequestDto
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.core.auth.AccountScope

/**
 * Best-effort native playback presence for the service-owned player.
 *
 * Presence is operational state, not a listening fact: this reporter never writes
 * the durable play outbox or creates a scrobble. Operations are consumed in the
 * latest-state order and dropped if their account is no longer current.
 *
 * A rapid skip or a long offline period used to enqueue one 5-second request per
 * observation behind [Channel.UNLIMITED]. The server replaces the current row by
 * playbackId and tombstones the previous occurrence, so intermediate updates for the
 * same account are superseded rather than replayed. At most one operation per
 * account is pending and at most one is in flight.
 *
 * A failed request is deliberately not retried. The service supersedes presence
 * operations quickly, and a retry of an obsolete occurrence is less useful than the
 * next observation of the track that is actually playing.
 */
class PlaybackPresenceReporter(
    private val api: MelodeeApi,
    private val session: LiveSessionManager,
    scope: CoroutineScope,
    private val enabled: () -> Boolean,
) {
    private enum class Kind { PLAYING, PAUSED, CLEAR }

    private data class Operation(
        val account: AccountScope,
        val kind: Kind,
        val trackId: String,
        val playbackId: String,
        val positionMs: Long = 0,
        val playedMs: Long = 0,
    )

    private val lock = Any()
    private val pending = LinkedHashMap<AccountScope, Operation>()
    private val signals = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (signal in signals) {
                while (true) {
                    val current = runCatching { session.currentAccount() }.getOrNull()
                    val currentScope = current?.let { AccountScope(it.serverId, it.accountId) }
                    if (currentScope == null || !enabled()) {
                        synchronized(lock) { pending.clear() }
                        break
                    }
                    val operation = synchronized(lock) {
                        // Another account's presence cannot be sent with this credential.
                        val iterator = pending.keys.iterator()
                        while (iterator.hasNext()) {
                            if (iterator.next() != currentScope) iterator.remove()
                        }
                        pending.remove(currentScope)
                    } ?: break
                    send(operation)
                }
            }
        }
    }

    fun update(
        account: AccountScope,
        trackId: String,
        playbackId: String,
        positionMs: Long,
        playedMs: Long,
        playing: Boolean,
    ) {
        enqueue(
            Operation(
                account = account,
                kind = if (playing) Kind.PLAYING else Kind.PAUSED,
                trackId = trackId,
                playbackId = playbackId,
                positionMs = positionMs,
                playedMs = playedMs,
            ),
        )
    }

    fun clear(account: AccountScope, trackId: String, playbackId: String) {
        enqueue(
            Operation(
                account = account,
                kind = Kind.CLEAR,
                trackId = trackId,
                playbackId = playbackId,
            ),
        )
    }

    private fun enqueue(operation: Operation) {
        synchronized(lock) {
            // The newest observation for an account is the only state the server needs.
            pending.remove(operation.account)
            pending[operation.account] = operation
            while (pending.size > MAX_PENDING_ACCOUNTS) {
                val oldest = pending.keys.firstOrNull() ?: break
                pending.remove(oldest)
            }
        }
        signals.trySend(Unit)
    }

    private suspend fun send(operation: Operation) {
        val current = runCatching { session.currentAccount() }.getOrNull() ?: return
        if (AccountScope(current.serverId, current.accountId) != operation.account) return
        ignoreFailureSuspend {
            withTimeoutOrNull(PRESENCE_TIMEOUT_MS) {
                session.authorized { origin, token ->
                    when (operation.kind) {
                        Kind.CLEAR -> api.deletePlaybackPresence(
                            origin,
                            token,
                            operation.trackId,
                            operation.playbackId,
                        )
                        Kind.PLAYING, Kind.PAUSED -> api.putPlaybackPresence(
                            origin,
                            token,
                            PlaybackPresenceRequestDto(
                                trackId = operation.trackId,
                                playbackId = operation.playbackId,
                                positionMs = operation.positionMs.coerceAtLeast(0),
                                playedMs = operation.playedMs.coerceAtLeast(0),
                                state = if (operation.kind == Kind.PLAYING) "playing" else "paused",
                            ),
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val PRESENCE_TIMEOUT_MS = 5_000L
        const val MAX_PENDING_ACCOUNTS = 4
    }
}
