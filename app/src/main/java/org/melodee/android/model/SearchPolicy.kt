package org.melodee.android.model

/**
 * The one debounce/length policy for phone search.
 *
 * The text field stays instantaneous; only the network search waits. A single
 * character is not sent to the server, and a 400 ms pause costs at most one
 * grouped `/search` request. Keeping the policy pure makes it testable without an
 * Android ViewModel.
 */
object SearchPolicy {
    const val DEBOUNCE_MS: Long = 400L
    const val MIN_QUERY_LENGTH: Int = 2

    fun normalize(query: String): String = query.trim()

    fun isSearchable(query: String): Boolean =
        normalize(query).length >= MIN_QUERY_LENGTH
}
