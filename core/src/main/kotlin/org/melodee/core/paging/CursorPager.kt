package org.melodee.core.paging

/**
 * One cursor page exactly as the native API publishes it.
 *
 * `nextCursor` is `null` when the server reports no continuation; it is never
 * inferred from the item count, because a full page is not proof of more data.
 */
data class CursorPage<T>(
    val items: List<T>,
    val nextCursor: String?,
)

data class CursorPageState<T>(
    val items: List<T> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val endReached: Boolean = false,
    val error: String? = null,
    /** Monotonic identity of the current query; stale results never apply. */
    val generation: Long = 0,
) {
    val isEmpty: Boolean get() = items.isEmpty() && !loading && error == null
}

/**
 * Cursor pagination policy shared by phone lists and the Android Auto bridge.
 *
 * Responsibilities kept out of UI and transport code:
 * - a single in-flight load; concurrent callers are ignored rather than duplicated;
 * - a new generation invalidates every in-flight result, so a superseded search
 *   cannot overwrite a newer one;
 * - repeated cursors are detected and classified as end-of-list instead of looping;
 * - completion, emptiness, cancellation and retryable failure are distinct states;
 * - the loaded item count is never presented as the catalog total.
 *
 * The pager never mutates UI state; it returns an immutable [LoadResult] and the
 * caller applies it only when [isCurrent] still holds for that generation.
 */
class CursorPager<T>(
    private val fetch: suspend (cursor: String?) -> CursorPage<T>,
) {
    private var activeGeneration = 0L
    private val seenCursors = HashSet<String>()
    private var loading = false

    /** Start a fresh first page for a new query identity. */
    fun begin(generation: Long) {
        activeGeneration = generation
        seenCursors.clear()
        loading = false
    }

    fun isCurrent(generation: Long): Boolean = generation == activeGeneration

    val isBusy: Boolean get() = loading

    suspend fun first(): LoadResult<T> {
        val generation = activeGeneration
        // A refresh cancels the logical continuation chain but keeps the same
        // generation, so a caller-initiated refresh cannot resurrect old cursors.
        seenCursors.clear()
        return load(generation, cursor = null)
    }

    suspend fun more(cursor: String?, generation: Long = activeGeneration): LoadResult<T> {
        if (cursor == null) return LoadResult.Finished(current = null)
        if (cursor in seenCursors) return LoadResult.Finished(current = null)
        return load(generation, cursor = cursor)
    }

    private suspend fun load(generation: Long, cursor: String?): LoadResult<T> {
        if (!isCurrent(generation)) return LoadResult.Stale(generation)
        if (loading) return LoadResult.Ignored
        loading = true
        val page = try {
            fetch(cursor)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            loading = false
            throw cancelled
        } catch (error: Exception) {
            loading = false
            return if (isCurrent(generation)) {
                LoadResult.Failed(error, generation)
            } else {
                LoadResult.Stale(generation)
            }
        }
        loading = false
        if (!isCurrent(generation)) return LoadResult.Stale(generation)
        cursor?.let(seenCursors::add)
        val next = page.nextCursor
        val end = next == null || next == cursor || next in seenCursors
        return LoadResult.Loaded(
            items = page.items,
            nextCursor = if (end) null else next,
            endReached = end,
            generation = generation,
        )
    }

    sealed interface LoadResult<out T> {
        data class Loaded<T>(
            val items: List<T>,
            val nextCursor: String?,
            val endReached: Boolean,
            val generation: Long,
        ) : LoadResult<T>

        /** A newer query superseded this response. The caller must not apply it. */
        data class Stale(val generation: Long) : LoadResult<Nothing>

        data class Failed(val error: Exception, val generation: Long) : LoadResult<Nothing>

        /** No further page can be requested (no cursor, or a repeated cursor). */
        data class Finished(val current: CursorPageState<*>?) : LoadResult<Nothing>

        /** A load was already running; the caller must not spawn a duplicate. */
        data object Ignored : LoadResult<Nothing>
    }

    companion object {
        /**
         * Append a page while preserving legitimate duplicate entries.
         *
         * When [keyOf] is supplied, an item already present is skipped. Playlist
         * entries must pass `null` so the same Track at two positions survives.
         */
        fun <T> append(
            previous: List<T>,
            next: List<T>,
            keyOf: ((T) -> String)?,
        ): List<T> {
            if (keyOf == null) return previous + next
            val seen = previous.mapTo(HashSet()) { keyOf(it) }
            return previous + next.filter { seen.add(keyOf(it)) }
        }
    }
}
