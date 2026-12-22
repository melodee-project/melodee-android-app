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
 * the durable play outbox or creates a scrobble. Operations are consumed in enqueue
 * order, tagged with the account that produced them and dropped if that account is
 * no longer current. That keeps a late write/clear from following a new account.
 *
 * A failed request is deliberately not retried. The service supersedes presence
 * operations quickly, and a retry of an obsolete occurrence is less useful than
 * the next observation of the track that is actually playing.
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

    private val operations = Channel<Operation>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (operation in operations) {
                if (!enabled()) continue
                val current = runCatching { session.currentAccount() }.getOrNull() ?: continue
                if (AccountScope(current.serverId, current.accountId) != operation.account) continue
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
        operations.trySend(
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
        operations.trySend(
            Operation(
                account = account,
                kind = Kind.CLEAR,
                trackId = trackId,
                playbackId = playbackId,
            ),
        )
    }

    private companion object {
        const val PRESENCE_TIMEOUT_MS = 5_000L
    }
}
