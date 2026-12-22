package org.melodee.android.model

/** The source a Home shuffle mix draws from. */
enum class ShuffleSource {
    EVERYTHING,
    FAVORITES,
    MY_RATED,
    COMMUNITY_RATED,
}

/**
 * A persisted Home shuffle-mix choice.
 *
 * [minRating] is inclusive and only meaningful for the rated sources. Disliked
 * tracks, releases and credited artists are always excluded, independent of this
 * choice, so there is deliberately no "include dislikes" field.
 */
data class ShuffleMix(
    val source: ShuffleSource = ShuffleSource.EVERYTHING,
    val minRating: Int = 4,
) {
    init {
        require(minRating in 1..5)
    }

    fun summary(): String = when (source) {
        ShuffleSource.EVERYTHING -> "Everything"
        ShuffleSource.FAVORITES -> "Your favorites"
        ShuffleSource.MY_RATED -> "Your $minRating-star and up"
        ShuffleSource.COMMUNITY_RATED -> "Community $minRating-star and up"
    }
}

/** How the playback service obtains later pages of a Shuffle Mix. */
enum class ShuffleMixMode {
    /** Seeded cursor over /tracks/random; cursor null means the source ended. */
    SEEDED_CURSOR,

    /** Repeated favorite-only random pages; there is no server cursor. */
    RANDOM_FAVORITES,

    /** Cursor over /favorites, with each newly fetched page shuffled before append. */
    FAVORITES_CURSOR,

    /** No continuation; the first page is finite. */
    NONE,
}

/**
 * The continuation of a server-paged Shuffle Mix.
 *
 * [mode] matters because a null [nextCursor] means different things: exhausted for a
 * cursor source, but "request another random batch" for [ShuffleMixMode.RANDOM_FAVORITES].
 * [exhausted] is therefore explicit and is persisted with the authoritative queue.
 */
data class ShuffleMixState(
    val source: ShuffleSource,
    val minRating: Int,
    val mode: ShuffleMixMode,
    val seed: String? = null,
    val nextCursor: String? = null,
    val exhausted: Boolean = false,
) {
    init {
        require(minRating in 1..5)
        require(mode != ShuffleMixMode.SEEDED_CURSOR || !seed.isNullOrBlank())
    }

    val canContinue: Boolean
        get() = !exhausted && when (mode) {
            ShuffleMixMode.SEEDED_CURSOR,
            ShuffleMixMode.FAVORITES_CURSOR -> !nextCursor.isNullOrBlank()
            ShuffleMixMode.RANDOM_FAVORITES -> true
            ShuffleMixMode.NONE -> false
        }
}

/**
 * Pure capability-to-continuation policy shared by the phone and tests.
 *
 * Favorites always get a continuation on a supported server: a confirmed seeded
 * server keeps its stable order, a mix-filter server uses random favorite batches,
 * and older servers or an unavailable capability probe use the canonical favorites
 * cursor. A failed cold-start probe must never silently reduce Favorites to 100 Tracks.
 */
fun shuffleMixModeFor(
    source: ShuffleSource,
    capabilitiesConfirmed: Boolean,
    seededRandomPaging: Boolean,
    mixFilters: Boolean,
): ShuffleMixMode {
    if (source == ShuffleSource.FAVORITES) {
        if (capabilitiesConfirmed && seededRandomPaging && mixFilters) {
            return ShuffleMixMode.SEEDED_CURSOR
        }
        if (capabilitiesConfirmed && mixFilters) return ShuffleMixMode.RANDOM_FAVORITES
        return ShuffleMixMode.FAVORITES_CURSOR
    }
    if (capabilitiesConfirmed && seededRandomPaging && mixFilters) return ShuffleMixMode.SEEDED_CURSOR
    return ShuffleMixMode.NONE
}

/**
 * The randomization guard shared by every shuffle source.
 *
 * A track is disqualified if it is disliked, if any known containing release is
 * disliked, or if any known credited artist is disliked. Unknown context cannot be
 * checked here; the server's dislike filters cover that case.
 */
fun ListenerIndex.disallows(track: Track): Boolean =
    trackDisliked(track.id) ||
        (track.albumId.isNotBlank() && releaseDisliked(track.albumId)) ||
        (track.artistId.isNotBlank() && artistDisliked(track.artistId))
