package org.melodee.core.paging

/**
 * Server-published pagination bounds.
 *
 * The native API historically fixed the default at 25 and the maximum at 100.
 * Melodee 1.18 made both configurable and reported them on `GET /capabilities`.
 * Older deployments omit `defaultPageSize` and always use the historical bounds,
 * so those remain the fallback.
 *
 * A larger server maximum is a permission, not a request target. The client keeps
 * its own small page sizes and only lowers them when this policy requires it.
 */
data class ServerPageLimits(
    val defaultPageSize: Int = LEGACY_DEFAULT_PAGE_SIZE,
    val maxPageSize: Int = LEGACY_MAX_PAGE_SIZE,
) {
    init {
        require(maxPageSize in 1..HARD_MAX_PAGE_SIZE) { "maxPageSize must be 1-$HARD_MAX_PAGE_SIZE" }
        require(defaultPageSize in 1..maxPageSize) { "defaultPageSize must be 1-maxPageSize" }
    }

    /**
     * A request size no higher than the user/deployment chose or the server allows.
     * [localCap] is the app's own ceiling for this class of request.
     */
    fun limit(requested: Int, localCap: Int = HARD_MAX_PAGE_SIZE): Int {
        val safeCap = localCap.coerceIn(1, maxPageSize)
        return requested.coerceIn(1, safeCap)
    }

    companion object {
        const val LEGACY_DEFAULT_PAGE_SIZE: Int = 25
        const val LEGACY_MAX_PAGE_SIZE: Int = 100
        const val HARD_MAX_PAGE_SIZE: Int = 1_000

        val LEGACY: ServerPageLimits = ServerPageLimits()

        /**
         * Tolerate older or malformed capability documents without allowing a zero,
         * negative or unbounded page size to reach the transport.
         */
        fun fromCapabilities(defaultPageSize: Int, maxPageSize: Int): ServerPageLimits {
            val max = maxPageSize.takeIf { it in 1..HARD_MAX_PAGE_SIZE } ?: LEGACY_MAX_PAGE_SIZE
            val fallbackDefault = LEGACY_DEFAULT_PAGE_SIZE.coerceAtMost(max)
            val default = defaultPageSize.takeIf { it in 1..max } ?: fallbackDefault
            return ServerPageLimits(defaultPageSize = default, maxPageSize = max)
        }
    }
}
