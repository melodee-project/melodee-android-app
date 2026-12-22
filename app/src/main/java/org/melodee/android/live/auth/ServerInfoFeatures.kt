package org.melodee.android.live.auth

/**
 * Additive catalog sorting arrived in Melodee 1.15.0. The capabilities response
 * has no dedicated flag for it, so the client uses the server version rather than
 * showing a sort control the server would silently ignore.
 *
 * Unknown or unparseable versions stay unsupported; the historical order remains
 * correct and no misleading sort label is shown.
 */
val ServerInfo.supportsCatalogSort: Boolean
    get() = serverVersionAtLeast(serverVersion, major = 1, minor = 15, patch = 0)

internal fun serverVersionAtLeast(
    version: String,
    major: Int,
    minor: Int,
    patch: Int,
): Boolean {
    val numbers = version.trim()
        .removePrefix("v")
        .removePrefix("V")
        .split(Regex("[^0-9]+"))
        .filter(String::isNotEmpty)
        .take(3)
    if (numbers.isEmpty()) return false
    val actualMajor = numbers[0].toIntOrNull() ?: return false
    val actualMinor = numbers.getOrNull(1)?.toIntOrNull() ?: 0
    val actualPatch = numbers.getOrNull(2)?.toIntOrNull() ?: 0
    return when {
        actualMajor != major -> actualMajor > major
        actualMinor != minor -> actualMinor > minor
        else -> actualPatch >= patch
    }
}
