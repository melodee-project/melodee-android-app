package org.melodee.core.stream

/**
 * Pure decisions for one authenticated stream connection.
 *
 * Kept free of Media3/OkHttp so the rules can be tested without a device:
 * - a credential is resolved for **each** connection, never captured for the
 *   lifetime of the player;
 * - `Range` is preserved by the transport, and a resumed range carries `If-Range`
 *   only when a strong validator for that exact representation is known;
 * - a response validator that disagrees with the one that was sent means the server
 *   is serving different bytes, so the caller must discard the cached ranges rather
 *   than splice them.
 */
data class StreamRequestPlan(
    val headers: Map<String, String>,
    val requestedRange: Boolean,
    val sentValidator: String?,
)

sealed interface StreamResponseCheck {
    /** The response is consistent with what was requested. [validator] may be new. */
    data class Consistent(val validator: String?) : StreamResponseCheck

    /** The server is serving different bytes than the validator we resumed from. */
    data object AssetChanged : StreamResponseCheck
}

object StreamRequestPolicy {
    const val HEADER_AUTHORIZATION = "Authorization"
    const val HEADER_ACCEPT = "Accept"
    const val HEADER_IF_RANGE = "If-Range"
    private const val ACCEPT_STREAM = "*/*"

    fun plan(
        bearer: String,
        position: Long,
        knownValidator: String?,
    ): StreamRequestPlan {
        val headers = linkedMapOf(
            HEADER_AUTHORIZATION to "Bearer $bearer",
            HEADER_ACCEPT to ACCEPT_STREAM,
        )
        val requestsRange = position > 0
        val sentValidator = if (requestsRange) knownValidator else null
        if (sentValidator != null) headers[HEADER_IF_RANGE] = sentValidator
        return StreamRequestPlan(headers, requestsRange, sentValidator)
    }

    fun check(sentValidator: String?, responseValidator: String?): StreamResponseCheck =
        when {
            sentValidator != null && responseValidator != null && sentValidator != responseValidator ->
                StreamResponseCheck.AssetChanged
            else -> StreamResponseCheck.Consistent(responseValidator)
        }
}
