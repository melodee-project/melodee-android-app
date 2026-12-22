package org.melodee.android.testing

import android.content.Context
import java.net.InetAddress
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer

/**
 * Deterministic native-v1 fixture server for instrumentation tests.
 *
 * It mirrors the audited Rust contract: public capability discovery, the device
 * authorization grant, cursor pages, Releases/Tracks, listener state, play
 * reporting, artwork, and an authenticated byte-range stream with a strong ETag.
 * All credentials and identities are synthetic.
 */
class MockMelodeeServer(
    context: Context,
    private val playMinimumPlayedMs: Int = 30_000,
    private val playMinimumFractionBasisPoints: Int = 5_000,
) : AutoCloseable {
    /**
     * Test-only response interception. Return null for the normal fixture behavior,
     * or a response to simulate a slow page, range failure, corrupt stream or 5xx.
     */
    @Volatile
    var responseOverride: ((RecordedRequest) -> MockResponse?)? = null

    private val audioBytes = context.assets.open("audio/first-light.ogg").use { it.readBytes() }
    val streamEtag: String = "\"sha256:" + audioBytes.size.toString(16).padStart(64, '0') + "\""

    private val server = MockWebServer().apply {
        dispatcher = Dispatcher()
        // Bind IPv4 loopback explicitly. The default `start()` resolves "localhost",
        // which can bind IPv6 `::1` on a physical phone while the client resolves
        // IPv4 first, making fixture tests device-dependent.
        start(InetAddress.getByName("127.0.0.1"), 0)
    }

    val url: String get() = server.url("/").toString()

    /** Requests observed, for assertions about the migrated request graph. */
    val requests = mutableListOf<String>()

    /** Presence PUT JSON bodies observed, for threshold/lifecycle assertions. */
    val presencePuts = mutableListOf<String>()

    /** Authenticated fixture audio for a test-supplied track id/response. */
    fun audioStreamResponseForTest(request: RecordedRequest, etag: String = streamEtag): MockResponse =
        Dispatcher().stream(request, etag)

    override fun close() {
        server.shutdown()
    }

    private inner class Dispatcher : okhttp3.mockwebserver.Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.requestUrl?.encodedPath ?: return notFound("missing path")
            val method = request.method ?: "GET"
            synchronized(requests) { requests += "$method $path" }
            if (method == "PUT" && path == "/api/v1/playback/presence") {
                val body = request.body.readUtf8()
                synchronized(presencePuts) { presencePuts += body }
            }
            responseOverride?.invoke(request)?.let { return it }
            return when {
                method == "GET" && path == "/api/v1/auth/capabilities" -> json(AUTH_CAPABILITIES)
                method == "POST" && path == "/api/v1/auth/device/code" -> json(deviceCodeJson())
                method == "POST" && path == "/api/v1/auth/device/token" -> json(DEVICE_TOKEN)
                method == "DELETE" && path == "/api/v1/auth/automation-tokens/self" ->
                    MockResponse().setResponseCode(204)
                method == "GET" && path == "/api/v1/auth/principal" -> json(PRINCIPAL)
                method == "GET" && path == "/api/v1/capabilities" ->
                    json(capabilitiesJson(playMinimumPlayedMs, playMinimumFractionBasisPoints))

                method == "GET" && path == "/api/v1/releases" -> json(releasesJson())
                method == "GET" && path == "/api/v1/releases/release-1" -> json(releaseDetailJson())
                method == "GET" && path == "/api/v1/artists" -> json(artistsJson())
                method == "GET" && path == "/api/v1/artists/artist-1" -> json(artistDetailJson())
                method == "GET" && path == "/api/v1/tracks" -> json(tracksJson())
                method == "GET" && path == "/api/v1/tracks/random" -> json(tracksJson())
                method == "GET" && path == "/api/v1/tracks/track-1" -> json(trackDetailJson("track-1", "Solar Wind"))
                method == "GET" && path == "/api/v1/tracks/track-2" -> json(trackDetailJson("track-2", "Aurora"))
                method == "GET" && path == "/api/v1/search" -> json(searchJson())
                method == "GET" && path == "/api/v1/favorites" -> json(favoritesJson())
                method == "GET" && path == "/api/v1/playlists" -> json(emptyListJson())
                method == "GET" && path == "/api/v1/playlists/playlist-1" -> json(playlistDetailJson())
                method == "GET" && path == "/api/v1/history/recent" -> json(recentJson())
                method == "GET" && path == "/api/v1/stats/catalog" -> json(catalogStatsJson())
                method == "GET" && path == "/api/v1/stats/listening" -> json(listeningStatsJson())
                method == "GET" && path == "/api/v1/user-state/export" -> json(userStateJson())
                method == "POST" && path == "/api/v1/plays" -> json("""
                    {"eventId":"e","trackId":"track-1","qualification":"qualified",
                     "recorded":true,"policyRevision":1}
                """, 201)

                method == "PUT" && path == "/api/v1/tracks/track-1/favorite" ->
                    json("""{"trackId":"track-1","favorite":true}""")
                method == "DELETE" && path == "/api/v1/tracks/track-1/favorite" ->
                    json("""{"trackId":"track-1","favorite":false}""")
                method == "GET" && path == "/api/v1/tracks/track-1/listener-state" ->
                    json("""{"favorite":false,"rating":null,"disliked":false,"pinned":false}""")
                method == "PUT" && path == "/api/v1/tracks/track-1/rating" -> MockResponse().setResponseCode(204)
                method == "DELETE" && path == "/api/v1/tracks/track-1/rating" -> MockResponse().setResponseCode(204)
                method == "PUT" && path == "/api/v1/tracks/track-1/dislike" -> MockResponse().setResponseCode(204)
                method == "DELETE" && path == "/api/v1/tracks/track-1/dislike" -> MockResponse().setResponseCode(204)
                method == "PUT" && path == "/api/v1/tracks/track-1/pin" ->
                    json("""{"trackId":"track-1","pinned":true}""")
                method == "DELETE" && path == "/api/v1/tracks/track-1/pin" ->
                    json("""{"trackId":"track-1","pinned":false}""")

                method == "GET" && path == "/api/v1/artists/artist-1/favorite" ->
                    json("""{"artistId":"artist-1","favorite":false}""")
                method == "PUT" && path == "/api/v1/artists/artist-1/favorite" ->
                    json("""{"artistId":"artist-1","favorite":true}""")
                method == "DELETE" && path == "/api/v1/artists/artist-1/favorite" ->
                    json("""{"artistId":"artist-1","favorite":false}""")
                method == "PUT" && path == "/api/v1/artists/artist-1/rating" -> MockResponse().setResponseCode(204)
                method == "DELETE" && path == "/api/v1/artists/artist-1/rating" -> MockResponse().setResponseCode(204)
                method == "PUT" && path == "/api/v1/artists/artist-1/dislike" -> MockResponse().setResponseCode(204)
                method == "DELETE" && path == "/api/v1/artists/artist-1/dislike" -> MockResponse().setResponseCode(204)
                method == "PUT" && path == "/api/v1/artists/artist-1/pin" ->
                    json("""{"artistId":"artist-1","pinned":true}""")
                method == "DELETE" && path == "/api/v1/artists/artist-1/pin" ->
                    json("""{"artistId":"artist-1","pinned":false}""")
                method == "GET" && path == "/api/v1/favorites/artists" ->
                    json("""{"items":[{"id":"artist-1","name":"Aurora"}],"nextCursor":null}""")
                method == "GET" && path == "/api/v1/ratings/artists" ->
                    json("""{"items":[{"id":"artist-1","name":"Aurora","rating":4,"ratedAtMillis":1}],"nextCursor":null}""")

                method == "GET" && path == "/api/v1/releases/release-1/favorite" ->
                    json("""{"releaseId":"release-1","favorite":false}""")
                method == "PUT" && path == "/api/v1/releases/release-1/favorite" ->
                    json("""{"releaseId":"release-1","favorite":true}""")
                method == "DELETE" && path == "/api/v1/releases/release-1/favorite" ->
                    json("""{"releaseId":"release-1","favorite":false}""")
                method == "PUT" && path == "/api/v1/releases/release-1/rating" -> MockResponse().setResponseCode(204)
                method == "DELETE" && path == "/api/v1/releases/release-1/rating" -> MockResponse().setResponseCode(204)
                method == "PUT" && path == "/api/v1/releases/release-1/dislike" -> MockResponse().setResponseCode(204)
                method == "DELETE" && path == "/api/v1/releases/release-1/dislike" -> MockResponse().setResponseCode(204)
                method == "PUT" && path == "/api/v1/releases/release-1/pin" ->
                    json("""{"releaseId":"release-1","pinned":true}""")
                method == "DELETE" && path == "/api/v1/releases/release-1/pin" ->
                    json("""{"releaseId":"release-1","pinned":false}""")
                method == "GET" && path == "/api/v1/ratings/releases" ->
                    json("""{"items":[{"id":"release-1","title":"Northern Lights","mainArtist":"Aurora","rating":3,"ratedAtMillis":1}],"nextCursor":null}""")

                path == "/api/v1/playback/presence" &&
                    (method == "PUT" || method == "DELETE") -> MockResponse().setResponseCode(204)

                path.startsWith("/api/v1/artworks/") -> notFound("artwork")
                path == "/api/v1/tracks/track-1/stream" -> stream(request)
                path == "/api/v1/tracks/track-2/stream" -> stream(request)
                else -> notFound("unexpected $method $path")
            }
        }

        fun stream(request: RecordedRequest, responseEtag: String = streamEtag): MockResponse {
            if (request.getHeader("Authorization")?.startsWith("Bearer ") != true) {
                return MockResponse().setResponseCode(401)
                    .addHeader("Content-Type", "application/json")
                    .setBody("""{"error":{"code":"unauthenticated","message":"credential required"}}""")
            }
            val range = request.getHeader("Range")
            val ifRange = request.getHeader("If-Range")
            if (ifRange != null && ifRange != responseEtag) {
                // The server ignores the range when the validator no longer matches.
                return MockResponse().setResponseCode(200)
                    .addHeader("Content-Type", "audio/ogg")
                    .addHeader("Accept-Ranges", "bytes")
                    .addHeader("ETag", responseEtag)
                    .addHeader("Cache-Control", "private, max-age=0, must-revalidate")
                    .setBody(Buffer().write(audioBytes))
            }
            val match = Regex("bytes=(\\d+)-(\\d*)").find(range.orEmpty())
            if (match == null) {
                return MockResponse().setResponseCode(200)
                    .addHeader("Content-Type", "audio/ogg")
                    .addHeader("Accept-Ranges", "bytes")
                    .addHeader("ETag", responseEtag)
                    .addHeader("Cache-Control", "private, max-age=0, must-revalidate")
                    .setBody(Buffer().write(audioBytes))
            }
            val start = match.groupValues[1].toInt()
            if (start >= audioBytes.size) {
                return MockResponse().setResponseCode(416)
                    .addHeader("Content-Range", "bytes */${audioBytes.size}")
                    .addHeader("Content-Type", "application/json")
                    .setBody("""{"error":{"code":"range_not_satisfiable","message":"bad range"}}""")
            }
            val end = match.groupValues[2].toIntOrNull()?.coerceAtMost(audioBytes.size - 1)
                ?: (audioBytes.size - 1)
            val slice = audioBytes.copyOfRange(start, end + 1)
            return MockResponse().setResponseCode(206)
                .addHeader("Content-Type", "audio/ogg")
                .addHeader("Accept-Ranges", "bytes")
                .addHeader("ETag", responseEtag)
                .addHeader("Content-Range", "bytes $start-$end/${audioBytes.size}")
                .addHeader("Cache-Control", "private, max-age=0, must-revalidate")
                .setBody(Buffer().write(slice))
        }

        private fun notFound(message: String) = MockResponse()
            .setResponseCode(404)
            .addHeader("Content-Type", "application/json")
            .setBody("""{"error":{"code":"not_found","message":"$message"}}""")

        private fun json(body: String, status: Int = 200): MockResponse = MockResponse()
            .setResponseCode(status)
            .addHeader("Content-Type", "application/json")
            .setBody(body.trimIndent())

        private fun deviceCodeJson() = """
            {"deviceCode":"device-1","userCode":"ABCD-EFGH",
             "verificationUri":"${url.trimEnd('/')}/auth/device","expiresIn":600,"interval":5}
        """

        private fun emptyListJson() = """{"items":[],"nextCursor":null}"""

        private fun releasesJson() = """
            {"items":[
               {"id":"release-1","title":"Northern Lights","kind":"real","classification":"studio",
                "originalYear":2021,"revision":1,"mainArtist":{"id":"artist-1","name":"Aurora"}}],
             "nextCursor":"release-page-2"}
        """

        private fun releaseDetailJson() = """
            {"id":"release-1","title":"Northern Lights","kind":"real","classification":"studio",
             "originalYear":2021,"revision":1,"mainArtist":{"id":"artist-1","name":"Aurora"},
             "listenerState":{"favorite":false,"rating":3,"disliked":false,"pinned":false},
             "tracks":[
               {"id":"m-1","discNumber":1,"position":1,"isAddition":false,
                "track":{"id":"track-1","title":"Solar Wind"}},
               {"id":"m-2","discNumber":1,"position":2,"isAddition":false,
                "displayTitle":"Aurora (edit)","track":{"id":"track-2","title":"Aurora"}}]}
        """

        private fun artistsJson() = """
            {"items":[{"id":"artist-1","name":"Aurora"}],"nextCursor":null}
        """

        private fun artistDetailJson() = """
            {"id":"artist-1","name":"Aurora","kind":"group","revision":1,"aliases":[],
             "listenerState":{"favorite":false,"rating":4,"disliked":false,"pinned":false},
             "releases":{"items":[
               {"id":"release-1","title":"Northern Lights","kind":"real","classification":"studio",
                "originalYear":2021,"revision":1,"mainArtist":{"id":"artist-1","name":"Aurora"}}],
              "nextCursor":null},
             "releaseCount":1,"trackCreditCount":2}
        """

        private fun tracksJson() = """
            {"items":[
               {"id":"track-1","title":"Solar Wind","durationMs":32000,"favorite":false},
               {"id":"track-2","title":"Aurora","durationMs":32000,"favorite":true}],
             "nextCursor":null}
        """

        private fun trackDetailJson(id: String, title: String) = """
            {"id":"$id","title":"$title","durationMs":32000,"favorite":false,"revision":1,
             "preferredAsset":{"id":"asset-$id","format":"ogg","digest":"digest-$id","playable":true,
                               "streamUrl":"/api/v1/tracks/$id/stream?asset=asset-$id"},
             "genres":["Ambient"],
             "credits":[{"artistId":"artist-1","artistName":"Aurora","role":"performer","position":1}],
             "memberships":[{"id":"m-$id","releaseId":"release-1","releaseTitle":"Northern Lights",
                             "releaseKind":"real","discNumber":1,"position":1,"isAddition":false}],
             "membershipTotal":1,"membershipsTruncated":false,
             "listenerState":{"favorite":false,"rating":4,"disliked":false,"pinned":false}}
        """

        private fun searchJson() = """
            {"artists":[{"id":"artist-1","name":"Aurora"}],
             "releases":[{"id":"release-1","title":"Northern Lights","kind":"real",
                          "classification":"studio","originalYear":2021,"revision":1,
                          "mainArtist":{"id":"artist-1","name":"Aurora"}}],
             "tracks":[{"id":"track-1","title":"Solar Wind","durationMs":32000,"favorite":false}],
             "nextCursors":{}}
        """

        private fun favoritesJson() = """
            {"items":[{"id":"track-2","title":"Aurora","durationMs":32000,"favorite":true}],
             "nextCursor":null}
        """

        private fun recentJson() = """
            {"items":[{"trackId":"track-1","title":"Solar Wind",
                       "lastPlayedAtMillis":1700000000000,"playCount":2}]}
        """

        private fun catalogStatsJson() = """
            {"plays":42,"artists":135,"releases":78,"tracks":732,
             "totalDurationMs":189460463}
        """

        private fun listeningStatsJson() = """
            {"fromMillis":1700000000000,"toMillis":1702592000000,"timezone":"UTC",
             "totals":{"plays":12,"playedMillis":3600000,"distinctTracks":8,
                       "distinctArtists":4,"distinctReleases":3},
             "days":[],
             "topTracks":[{"trackId":"track-1","title":"Solar Wind","plays":5,"playedMillis":1600000}],
             "topArtists":[{"artistId":"artist-1","name":"Aurora","plays":6,"playedMillis":1800000}],
             "topReleases":[{"releaseId":"release-1","title":"Northern Lights","plays":5,"playedMillis":1500000}]}
        """

        private fun userStateJson() = """
            {"digest":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
             "document":{"schema":"melodee-user-state/1",
               "favorites":[{"track":{"trackId":"track-1"}},{"track":{"trackId":"track-2"}}],
               "ratings":[{"track":{"trackId":"track-1"},"rating":4}],
               "dislikes":[{"track":{"trackId":"track-2"}}],
               "artistFavorites":[{"artist":{"artistId":"artist-1"}}],
               "artistRatings":[{"artist":{"artistId":"artist-1"},"rating":5}],
               "releaseFavorites":[{"release":{"releaseId":"release-1"}}],
               "releaseRatings":[],
               "artistDislikes":[{"artist":{"artistId":"artist-9"}}],
               "releaseDislikes":[{"release":{"releaseId":"release-9"}}],
               "trackPins":[{"track":{"trackId":"track-2"}}],
               "artistPins":[{"artist":{"artistId":"artist-1"}},{"artist":{"artistId":"artist-2"}}],
               "releasePins":[{"release":{"releaseId":"release-2"}}],
               "playlists":[{"id":"playlist-1"},{"id":"playlist-2"}]}}
        """

        private fun playlistDetailJson() = """
            {"id":"playlist-1","ownerId":"account-1","title":"Evening","description":null,
             "kind":"static","visibility":"private","revision":1,"entryCount":2,"updatedAtMillis":0,
             "owned":true,"artworkUrl":null,
             "entries":[
               {"id":"entry-1","trackId":"track-1","title":"Solar Wind","position":1,"available":true},
               {"id":"entry-2","trackId":"track-1","title":"Solar Wind","position":2,"available":true}]}
        """
    }

    private companion object {
        const val AUTH_CAPABILITIES = """
            {"magicLink":{"enabled":false},"recovery":{"enabled":false},
             "passkey":{"enabled":false},"google":{"enabled":false},
             "browserSessions":true,"bootstrap":"complete"}
        """
        const val DEVICE_TOKEN = """
            {"accessToken":"fixture-device-token","tokenType":"Bearer","expiresIn":2592000,
             "scopes":["catalog.read","catalog.favorite.write","listener.read","listener.write","playback.report"]}
        """
        const val PRINCIPAL = """
            {"accountId":"account-1","displayName":"Fixture Listener","status":"active",
             "capabilities":[],
             "automationScopes":["catalog.read","catalog.favorite.write","listener.read","listener.write","playback.report"],
             "authenticatedAtMillis":null}
        """
        private fun capabilitiesJson(
            playMinimumPlayedMs: Int,
            playMinimumFractionBasisPoints: Int,
        ) = """
            {"apiVersion":"v1","serverVersion":"test","authentication":["bearer","cookie"],
             "maxPageSize":100,"rangeStreaming":true,"streamValidator":"sha256",
             "playPolicyRevision":1,"playMinimumPlayedMs":$playMinimumPlayedMs,
             "playMinimumFractionBasisPoints":$playMinimumFractionBasisPoints,
             "nativePlaybackPresence":true,
             "seededRandomPaging":true,"mixFilters":true,"communityRatings":true}
        """
    }
}
