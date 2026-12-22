package org.melodee.android.playback

import org.melodee.android.catalog.MusicCatalog
import org.melodee.android.model.ListenerIndex
import org.melodee.android.model.Page
import org.melodee.android.model.ShuffleMix
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.model.Track
import org.melodee.android.model.disallows

/** One requested mix batch after local dislike and duplicate filtering. */
internal data class ShuffleMixBatch(
    val items: List<Track>,
    val state: ShuffleMixState,
    /** True when the request advanced the server cursor or reached the server end. */
    val requested: Boolean,
)

/**
 * Requests one later Shuffle Mix batch. The service remains the only caller and
 * owner of append/generation decisions; this class only resolves the endpoint and
 * applies the account's listener filters.
 */
internal class ShuffleMixPageLoader(private val catalog: MusicCatalog) {
    /**
     * Loads the first page for a mode that has a continuation. NONE/source-specific
     * one-shot reads remain with the phone's existing catalog code.
     */
    suspend fun initial(
        mode: ShuffleMixMode,
        mix: ShuffleMix,
        seed: String,
        listenerIndex: ListenerIndex,
        limit: Int = MusicCatalog.MAX_LIMIT,
    ): ShuffleMixBatch = when (mode) {
        ShuffleMixMode.SEEDED_CURSOR -> {
            val page = catalog.shuffleMixPage(mix, seed, cursor = null, limit = limit)
            val next = page.nextCursor?.takeUnless { it.isBlank() }
            ShuffleMixBatch(
                items = eligible(page.items, emptySet(), listenerIndex),
                state = ShuffleMixState(
                    source = mix.source,
                    minRating = mix.minRating,
                    mode = mode,
                    seed = seed,
                    nextCursor = next,
                    exhausted = next == null,
                ),
                requested = true,
            )
        }

        ShuffleMixMode.RANDOM_FAVORITES -> {
            val tracks = catalog.randomTracks(
                limit = limit,
                favoriteOnly = true,
                excludeDisliked = true,
                excludeDislikedReleases = true,
                excludeDislikedArtists = true,
            )
            ShuffleMixBatch(
                items = eligible(tracks, emptySet(), listenerIndex),
                state = ShuffleMixState(
                    source = mix.source,
                    minRating = mix.minRating,
                    mode = mode,
                ),
                requested = true,
            )
        }

        ShuffleMixMode.FAVORITES_CURSOR -> {
            val page = catalog.favorites(cursor = null, limit = limit)
            val next = page.nextCursor?.takeUnless { it.isBlank() }
            ShuffleMixBatch(
                items = eligible(page.items.shuffled(), emptySet(), listenerIndex),
                state = ShuffleMixState(
                    source = mix.source,
                    minRating = mix.minRating,
                    mode = mode,
                    nextCursor = next,
                    exhausted = next == null,
                ),
                requested = true,
            )
        }

        ShuffleMixMode.NONE -> ShuffleMixBatch(emptyList(), ShuffleMixState(
            mix.source, mix.minRating, ShuffleMixMode.NONE, exhausted = true,
        ), requested = false)
    }

    suspend fun next(
        state: ShuffleMixState,
        knownTrackIds: Set<String>,
        listenerIndex: ListenerIndex,
        limit: Int = MusicCatalog.MAX_LIMIT,
    ): ShuffleMixBatch {
        if (state.exhausted || state.mode == ShuffleMixMode.NONE) {
            return ShuffleMixBatch(emptyList(), state, requested = false)
        }
        val boundedLimit = limit.coerceIn(1, MusicCatalog.MAX_LIMIT)
        return when (state.mode) {
            ShuffleMixMode.SEEDED_CURSOR -> {
                val cursor = state.nextCursor ?: return ShuffleMixBatch(
                    emptyList(), state.copy(exhausted = true), requested = false,
                )
                val page = catalog.shuffleMixPage(
                    ShuffleMix(state.source, state.minRating),
                    state.seed ?: return ShuffleMixBatch(emptyList(), state.copy(exhausted = true), false),
                    cursor,
                    boundedLimit,
                )
                cursorBatch(state, page, knownTrackIds, listenerIndex, shuffle = false)
            }

            ShuffleMixMode.RANDOM_FAVORITES -> {
                val tracks = catalog.randomTracks(
                    limit = boundedLimit,
                    favoriteOnly = true,
                    excludeDisliked = true,
                    excludeDislikedReleases = true,
                    excludeDislikedArtists = true,
                )
                ShuffleMixBatch(
                    items = eligible(tracks, knownTrackIds, listenerIndex),
                    state = state,
                    requested = true,
                )
            }

            ShuffleMixMode.FAVORITES_CURSOR -> {
                val page = catalog.favorites(state.nextCursor, boundedLimit)
                cursorBatch(state, page, knownTrackIds, listenerIndex, shuffle = true)
            }

            ShuffleMixMode.NONE -> ShuffleMixBatch(emptyList(), state, requested = false)
        }
    }

    private fun cursorBatch(
        state: ShuffleMixState,
        page: Page<Track>,
        knownTrackIds: Set<String>,
        listenerIndex: ListenerIndex,
        shuffle: Boolean,
    ): ShuffleMixBatch {
        val previousCursor = state.nextCursor
        val next = page.nextCursor?.takeUnless { it.isBlank() || it == previousCursor }
        val nextState = state.copy(
            nextCursor = next,
            exhausted = next == null,
        )
        val source = if (shuffle) page.items.shuffled() else page.items
        return ShuffleMixBatch(
            items = eligible(source, knownTrackIds, listenerIndex),
            state = nextState,
            requested = true,
        )
    }

    private fun eligible(
        source: List<Track>,
        knownTrackIds: Set<String>,
        listenerIndex: ListenerIndex,
    ): List<Track> {
        val seen = HashSet(knownTrackIds)
        return source.filter { track ->
            seen.add(track.id) && !listenerIndex.disallows(track)
        }
    }
}
