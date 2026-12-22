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

/**
 * The continuation of a server-paged Shuffle Mix.
 *
 * The first page is started through the normal queue controller call. Later
 * pages are requested only by the playback service, using the same seed and
 * cursor, and this state is persisted with the authoritative queue.
 */
data class ShuffleMixState(
    val source: ShuffleSource,
    val minRating: Int,
    val seed: String,
    val nextCursor: String?,
) {
    init {
        require(minRating in 1..5)
    }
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
