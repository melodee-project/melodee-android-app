package org.melodee.android.live.api

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards against reintroducing the obsolete pre-migration request graph.
 *
 * The current Melodee server publishes Releases, Tracks, cursor pages and the
 * device-auth grant. None of the legacy paths below exist on it, so any occurrence
 * in runtime source is a regression rather than a compatibility shim.
 */
class ContractGuardTest {
    private val legacyPaths = listOf(
        "/api/v1/auth/authenticate",
        "/api/v1/auth/refresh-token",
        "/api/v1/auth/revoke",
        "/api/v1/user/me",
        "api/v1/user/me",
        "api/v1/albums",
        "api/v1/songs",
        "api/v1/artists/setrating",
        "api/v1/albums/setrating",
        "api/v1/songs/setrating",
        "api/v1/artists/starred",
        "api/v1/albums/starred",
        "api/v1/songs/starred",
        "api/v1/user/songs/liked",
        "api/v1/user/last-played",
        "song/stream/",
        "refresh-token",
        "playlist-evaluations",
        "/evaluations",
    )

    /** Paths the migrated client must use instead. */
    private val requiredPaths = listOf(
        "api/v1/auth/capabilities",
        "api/v1/auth/device/code",
        "api/v1/auth/device/token",
        "api/v1/auth/principal",
        "api/v1/auth/automation-tokens/self",
        "api/v1/capabilities",
        "api/v1/releases",
        "api/v1/artists",
        "api/v1/tracks",
        "api/v1/tracks/random",
        "api/v1/search",
        "api/v1/favorites",
        "api/v1/favorites/artists",
        "api/v1/favorites/releases",
        "api/v1/profile/avatar",
        "api/v1/mql/execute",
        "api/v1/playlists/import",
        "api/v1/ratings/artists",
        "api/v1/ratings/releases",
        "api/v1/history/recent",
        "api/v1/stats/listening",
        "api/v1/stats/catalog",
        "api/v1/user-state/export",
        "api/v1/playlists",
        "api/v1/plays",
        "api/v1/playback/presence",
        "api/v1/artworks",
    )

    @Test
    fun `runtime sources contain no legacy endpoint`() {
        val violations = mutableListOf<String>()
        runtimeSources().forEach { file ->
            val text = file.readText()
            legacyPaths.forEach { legacy ->
                if (text.contains(legacy, ignoreCase = true)) {
                    violations += "${file.path}: $legacy"
                }
            }
        }
        assertTrue("Legacy endpoint references found:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun `the migrated request graph is present`() {
        val combined = runtimeSources().joinToString("\n") { it.readText() }
        requiredPaths.forEach { required ->
            assertTrue("Migrated client is missing $required", combined.contains(required))
        }
    }

    @Test
    fun `the vendored contract carries the capability-gated playback additions`() {
        val contract = projectRoot().resolve("docs/api/openapi-v1.json").readText()
        listOf(
            "/api/v1/playback/presence",
            "includeDynamicCounts",
            "seededRandomPaging",
            "nativePlaybackPresence",
            "scrobbleThresholdReached",
            "X-Melodee-Presence",
        ).forEach { marker ->
            assertTrue("Vendored contract is missing $marker", contract.contains(marker))
        }
    }

    @Test
    fun `no runtime source decodes an opaque credential as a token format`() {
        val combined = runtimeSources().joinToString("\n") { it.readText() }
        // Opaque credentials must not be decoded, parsed or assumed to be JWTs.
        listOf("JWT", "jwtDecode", "parseJwt", "Bearer.", "split(\".\")").forEach { marker ->
            assertTrue("Credential decoding marker found: $marker", !combined.contains(marker))
        }
    }

    @Test
    fun `smoke scripts and docs do not encode the legacy contract`() {
        val scripts = projectRoot().resolve("scripts").listFiles().orEmpty().filter {
            it.extension == "py" || it.extension == "sh"
        }
        val violations = mutableListOf<String>()
        scripts.forEach { file ->
            val text = file.readText()
            legacyPaths.forEach { legacy ->
                if (text.contains(legacy, ignoreCase = true)) violations += "${file.name}: $legacy"
            }
        }
        assertTrue("Legacy endpoints in scripts:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    private fun runtimeSources(): List<File> {
        val roots = listOf(
            projectRoot().resolve("app/src/main"),
            projectRoot().resolve("core/src/main"),
        )
        return roots.flatMap { root ->
            root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
        }
    }

    private fun projectRoot(): File {
        val workingDirectory = System.getProperty("user.dir")
            ?: error("Could not locate the project root")
        var directory: File? = File(workingDirectory).absoluteFile
        while (directory != null) {
            if (File(directory, "settings.gradle.kts").exists()) return directory
            directory = directory.parentFile
        }
        error("Could not locate the project root")
    }
}
