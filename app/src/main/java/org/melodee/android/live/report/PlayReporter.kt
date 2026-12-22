package org.melodee.android.live.report

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.melodee.android.data.PendingPlayDao
import org.melodee.android.ignoreFailureSuspend
import org.melodee.android.data.PendingPlayEntity
import org.melodee.android.live.api.ApiException
import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.PlayRequestDto
import org.melodee.android.live.auth.LiveSessionManager
import org.melodee.android.live.auth.NotSignedInException
import org.melodee.android.live.auth.ReauthenticationRequiredException
import org.melodee.android.live.data.accountKey
import org.melodee.core.auth.AccountScope
import org.melodee.core.report.PendingPlay

/**
 * Reliable, idempotent playback reporting.
 *
 * Streaming bytes never records a play on the server; only `POST /api/v1/plays`
 * does. Every event therefore carries a client-generated `eventId` generated before
 * dispatch and persisted in a durable outbox. A retry after a lost response is an
 * idempotent replay (server returns `recorded: false`), never a second play.
 *
 * Failures retain the row for a later attempt. A `401`/`403` stops the flush so the
 * session layer can resolve the credential or the caller can decide to sign in;
 * a transient network failure backs off instead of spinning.
 */
class PlayReporter(
    private val dao: PendingPlayDao,
    private val session: LiveSessionManager,
    private val api: MelodeeApi,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val onQualifiedPlay: () -> Unit = {},
) {
    /**
     * Record a locally qualified play. The row is durable before any request is made.
     */
    suspend fun enqueue(account: AccountScope, play: PendingPlay) {
        dao.insert(
            PendingPlayEntity(
                eventId = play.eventId,
                accountKey = accountKey(account),
                trackId = play.trackId,
                playedMs = play.playedMs,
                completion = play.completion.wireValue,
                occurredAtMillis = play.occurredAtMillis,
                attempts = 0,
                lastAttemptAtMillis = 0,
            ),
        )
    }

    /** Background flush; never throws into the caller. */
    fun enqueueAndFlush(account: AccountScope, play: PendingPlay) {
        scope.launch {
            ignoreFailureSuspend { enqueue(account, play) }
            flush()
        }
    }

    private val flushMutex = Mutex()

    /**
     * Sends pending events for the signed-in account, oldest first.
     *
     * Concurrent callers are serialized so one outbox row cannot be sent twice or
     * have its attempt counter incremented by two overlapping flushes.
     *
     * @return number of events the server acknowledged.
     */
    suspend fun flush(limit: Int = MAX_BATCH): Int =
        flushMutex.withLock { flushLocked(limit) }

    private suspend fun flushLocked(limit: Int): Int {
        val account = session.currentAccount() ?: return 0
        val scope = AccountScope(account.serverId, account.accountId)
        var acknowledged = 0
        val pending = runCatching { dao.pending(accountKey(scope), limit) }.getOrElse { return 0 }
        for (row in pending) {
            if (row.attempts >= MAX_ATTEMPTS) {
                // Give up honestly rather than retrying forever; the play is lost.
                ignoreFailureSuspend { dao.delete(row.eventId) }
                continue
            }
            if (row.attempts > 0) {
                val backoffMs = RETRY_BASE_MS * (1L shl (row.attempts - 1).coerceAtMost(MAX_BACKOFF_SHIFT))
                if (now() - row.lastAttemptAtMillis < backoffMs) continue
            }
            val request = PlayRequestDto(
                eventId = row.eventId,
                trackId = row.trackId,
                playedMs = row.playedMs,
                completion = row.completion,
                occurredAtMillis = row.occurredAtMillis,
            )
            try {
                val response = session.authorized { origin, token -> api.reportPlay(origin, token, request) }
                ignoreFailureSuspend { dao.delete(row.eventId) }
                if (response.qualification == "qualified") onQualifiedPlay()
                acknowledged++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: NotSignedInException) {
                return acknowledged
            } catch (_: ReauthenticationRequiredException) {
                return acknowledged
            } catch (error: ApiException) {
                if (error.statusCode == 401 || error.statusCode == 403) return acknowledged
                ignoreFailureSuspend { dao.markAttempt(row.eventId, now()) }
            } catch (_: Exception) {
                ignoreFailureSuspend { dao.markAttempt(row.eventId, now()) }
                return acknowledged
            }
        }
        return acknowledged
    }

    suspend fun pendingCount(): Int = runCatching {
        val account = session.currentAccount() ?: return 0
        dao.pending(accountKey(AccountScope(account.serverId, account.accountId)), MAX_BATCH).size
    }.getOrDefault(0)

    suspend fun clearAccount(account: AccountScope) = runCatching { dao.deleteAccount(accountKey(account)) }

    private companion object {
        const val MAX_BATCH = 25
        const val MAX_ATTEMPTS = 5
        const val RETRY_BASE_MS = 30_000L
        const val MAX_BACKOFF_SHIFT = 4
    }
}
