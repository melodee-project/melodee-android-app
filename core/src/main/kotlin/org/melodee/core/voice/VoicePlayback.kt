package org.melodee.core.voice

import java.text.Normalizer
import java.util.Locale

/**
 * What the caller asked the assistant to play.
 *
 * [rawQuery] is the spoken search string. Assistant media intents normally also
 * supply the typed slots in [extras]; [fromSearch] prefers those, because a raw
 * sentence such as "Rosalindas Eyes by Billy Joel" is not a track title and the
 * server's track search only matches titles.
 */
data class VoiceQuery(
    val rawQuery: String = "",
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val playlist: String? = null,
    val focus: VoiceFocus = VoiceFocus.UNKNOWN,
) {
    val isEmpty: Boolean
        get() = rawQuery.isBlank() && title.isNullOrBlank() && artist.isNullOrBlank() &&
            album.isNullOrBlank() && playlist.isNullOrBlank()

    /** True when the request can be resolved as a specific song. */
    val hasTitle: Boolean get() = !title.isNullOrBlank()

    /** Search terms for the server's title/substring track filter, broadest first. */
    fun titleSearchTerms(): List<String> = VoiceText.searchTerms(title ?: rawQuery)

    companion object {
        const val EXTRA_QUERY = "query"
        const val EXTRA_TEXT = "android.intent.extra.TEXT"
        const val EXTRA_TITLE = "android.intent.extra.title"
        const val EXTRA_ARTIST = "android.intent.extra.artist"
        const val EXTRA_ALBUM = "android.intent.extra.album"
        const val EXTRA_PLAYLIST = "android.intent.extra.playlist"
        const val EXTRA_FOCUS = "android.intent.extra.focus"

        fun fromSearch(
            query: String?,
            extras: Map<String, String?> = emptyMap(),
        ): VoiceQuery {
            val raw = stripAssistantInvocation(
                stripAppSuffix(
                    clean(query)
                        ?: clean(extras[EXTRA_QUERY])
                        ?: clean(extras[EXTRA_TEXT])
                        ?: "",
                ),
            )
            val focus = focusOf(extras[EXTRA_FOCUS])
            var title = clean(extras[EXTRA_TITLE])
            var artist = clean(extras[EXTRA_ARTIST])
            var album = clean(extras[EXTRA_ALBUM])
            var playlist = clean(extras[EXTRA_PLAYLIST])

            if (title == null && artist == null && album == null && playlist == null && raw.isNotBlank()) {
                val split = splitArtist(raw)
                if (split != null) {
                    title = split.first
                    artist = split.second
                } else {
                    title = stripPlayPrefix(raw)
                }
            }

            // A typed slot can also arrive under the generic extra key. Move it to
            // the field the declared focus names so resolution does not search for
            // "Billy Joel" as a track title.
            when (focus) {
                VoiceFocus.ARTIST -> if (artist == null && title != null) {
                    artist = title
                    title = null
                }
                VoiceFocus.ALBUM -> if (album == null && title != null) {
                    album = title
                    title = null
                }
                VoiceFocus.PLAYLIST -> if (playlist == null && title != null) {
                    playlist = title
                    title = null
                }
                else -> Unit
            }

            return VoiceQuery(
                rawQuery = raw,
                title = title,
                artist = artist,
                album = album,
                playlist = playlist,
                focus = focus,
            )
        }

        private fun clean(value: String?): String? =
            value?.trim()?.trim('"', '\u201c', '\u201d')?.takeIf(String::isNotBlank)

        private fun stripPlayPrefix(value: String): String {
            val trimmed = value.trim()
            return if (trimmed.length > 5 && trimmed.startsWith("play ", ignoreCase = true)) {
                trimmed.substring(5).trim()
            } else {
                trimmed
            }
        }

        private fun stripAppSuffix(value: String): String =
            value.replace(
                Regex("\\s+on\\s+melodee\\s*$", RegexOption.IGNORE_CASE),
                "",
            ).trim()

        /**
         * Tolerates the retired "ask <app> to ..." sentence if it ever reaches the
         * app. Google's media intent normally strips the invocation before sending;
         * this keeps the direct `adb`/legacy path usable without pretending the
         * assistant will route that wording.
         */
        private fun stripAssistantInvocation(value: String): String {
            val trimmed = value.trim()
            for (prefix in listOf("ask melodee to ", "tell melodee to ", "ask melodee ", "tell melodee ")) {
                if (trimmed.startsWith(prefix, ignoreCase = true)) {
                    return trimmed.substring(prefix.length).trim()
                }
            }
            return trimmed
        }

        /**
         * Splits an unstructured "title by artist" query at the last " by ".
         * Assistant normally supplies explicit title/artist slots; this fallback
         * keeps direct intents (and the `adb` test path) usable without them.
         */
        private fun splitArtist(value: String): Pair<String, String>? {
            val regex = Regex("\\s+by\\s+", RegexOption.IGNORE_CASE)
            val match = regex.findAll(value).lastOrNull() ?: return null
            val title = stripPlayPrefix(value.substring(0, match.range.first))
            val artist = value.substring(match.range.last + 1).trim()
            if (title.isBlank() || artist.isBlank()) return null
            // "Stand by Me" is a title, not "Stand" by "Me". A single word on
            // each side is too ambiguous; leave it whole and let the title search
            // handle it. Typed assistant slots normally decide this case anyway.
            if (title.split(' ').size == 1 && artist.split(' ').size == 1) return null
            return title to artist
        }

        private fun focusOf(value: String?): VoiceFocus = when (
            value?.trim()?.lowercase(Locale.ROOT)
        ) {
            "vnd.android.cursor.item/artist",
            "vnd.android.cursor.item/artists" -> VoiceFocus.ARTIST
            "vnd.android.cursor.item/album",
            "vnd.android.cursor.item/albums" -> VoiceFocus.ALBUM
            "vnd.android.cursor.item/audio",
            "vnd.android.cursor.item/track",
            "vnd.android.cursor.item/tracks" -> VoiceFocus.TRACK
            "vnd.android.cursor.item/playlist",
            "vnd.android.cursor.item/playlists" -> VoiceFocus.PLAYLIST
            else -> VoiceFocus.UNKNOWN
        }
    }
}

enum class VoiceFocus { TRACK, ARTIST, ALBUM, PLAYLIST, UNKNOWN }

/**
 * Deterministic matching for voice results.
 *
 * The server normalizes search keys without stripping punctuation, so a spoken
 * title such as "Rosalindas Eyes" does not equal the stored "Rosalinda's Eyes".
 * Ranking therefore compares a punctuation- and accent-insensitive form and
 * keeps an artist mismatch from winning on a title collision.
 */
object VoiceText {
    const val EXACT_TITLE = 100
    const val TITLE_PREFIX = 80
    const val TITLE_CONTAINS = 60
    const val EXACT_ARTIST = 30
    const val ARTIST_CONTAINS = 15
    const val ARTIST_MISMATCH = -30

    fun normalize(value: String): String {
        if (value.isBlank()) return ""
        val decomposed = Normalizer.normalize(value, Normalizer.Form.NFKD)
        val result = StringBuilder(decomposed.length)
        var pendingSpace = false
        for (character in decomposed) {
            when {
                isCombiningMark(character) -> Unit
                isApostrophe(character) -> Unit
                character.isLetterOrDigit() -> {
                    if (pendingSpace && result.isNotEmpty()) result.append(' ')
                    pendingSpace = false
                    result.append(character.toString().lowercase(Locale.ROOT))
                }
                else -> pendingSpace = result.isNotEmpty()
            }
        }
        return result.toString()
    }

    /**
     * Search forms for a typed title. The original is tried first because the
     * server's exact/prefix search can use an apostrophe that the normalized
     * form drops; the shorter forms then recover punctuation and plural noise.
     */
    fun searchTerms(value: String?): List<String> {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isBlank()) return emptyList()
        val normalized = normalize(trimmed)
        if (normalized.isBlank()) return emptyList()
        val first = normalized.substringBefore(' ').trim()
        val singular = first.takeIf { it.length > 4 && it.endsWith("s") }?.dropLast(1)
        return listOf(trimmed, normalized, first, singular)
            .filterNotNull()
            .filter(String::isNotBlank)
            .distinctBy { it.lowercase(Locale.ROOT) }
    }

    fun titleScore(candidate: String, requested: String?): Int {
        val request = normalize(requested ?: return 0)
        if (request.isEmpty()) return 0
        val value = normalize(candidate)
        if (value.isEmpty()) return 0
        return when {
            value == request -> EXACT_TITLE
            value.startsWith("$request ") || request.startsWith("$value ") -> TITLE_PREFIX
            value.contains(request) || request.contains(value) -> TITLE_CONTAINS
            else -> 0
        }
    }

    fun artistScore(candidate: String, requested: String?): Int {
        val request = normalize(requested ?: return 0)
        if (request.isEmpty()) return 0
        val value = normalize(candidate)
        if (value.isEmpty()) return 0
        return when {
            value == request -> EXACT_ARTIST
            value.contains(request) || request.contains(value) -> ARTIST_CONTAINS
            else -> ARTIST_MISMATCH
        }
    }

    fun totalScore(title: String, artist: String, requested: VoiceQuery): Int =
        titleScore(title, requested.title) + artistScore(artist, requested.artist)

    private fun isCombiningMark(character: Char): Boolean {
        val type = Character.getType(character)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private fun isApostrophe(character: Char): Boolean =
        character == '\'' || character == '\u2018' || character == '\u2019' || character == '`'
}
