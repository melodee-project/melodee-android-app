package org.melodee.android.live.api

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StatsApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: MelodeeApi
    private lateinit var origin: ServerOrigin

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        origin = OriginPolicy.normalize(server.url("/").toString(), allowInsecureLoopback = true).getOrThrow()
        api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
    }

    @After fun tearDown() {
        server.shutdown()
    }

    @Test fun `stats endpoints parse and request fresh uncached reads`() = runTest {
        server.enqueue(json(CATALOG))
        server.enqueue(json(LISTENING))
        server.enqueue(json(USER_STATE))

        val catalog = api.catalogStats(origin, "token")
        val listening = api.listeningStats(
            origin = origin,
            accessToken = "token",
            timezone = "America/Chicago",
            fromMillis = 1_000,
            toMillis = 2_000,
            limit = 10,
        )
        val state = api.userStateExport(origin, "token")

        assertEquals(42L, catalog.plays)
        assertEquals(135L, catalog.artists)
        assertEquals(12L, listening.totals.plays)
        assertEquals("America/Chicago", listening.timezone)
        assertEquals(2, state.document.favorites.size)
        assertEquals(1, state.document.artistFavorites.size)
        assertEquals(1, state.document.playlists.size)

        val requests = List(3) { server.takeRequest() }
        assertEquals("/api/v1/stats/catalog", requests[0].path)
        val listeningPath = requests[1].path.orEmpty()
        assertTrue(listeningPath.startsWith("/api/v1/stats/listening?"))
        assertTrue(listeningPath.contains("timezone=America%2FChicago") ||
            listeningPath.contains("timezone=America/Chicago"))
        assertTrue(listeningPath.contains("fromMillis=1000"))
        assertTrue(listeningPath.contains("toMillis=2000"))
        assertTrue(listeningPath.contains("limit=10"))
        assertEquals("/api/v1/user-state/export", requests[2].path)
        requests.forEach { request ->
            assertTrue(
                "stats reads must bypass caches: ${request.path}",
                request.getHeader("Cache-Control").orEmpty().contains("no-cache"),
            )
            assertEquals("no-cache", request.getHeader("Pragma"))
        }
    }

    private fun json(body: String) = MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "application/json")
        .setBody(body.trimIndent())

    private companion object {
        const val CATALOG = """
            {"plays":42,"artists":135,"releases":78,"tracks":732,"totalDurationMs":189460463}
        """
        const val LISTENING = """
            {"fromMillis":1000,"toMillis":2000,"timezone":"America/Chicago",
             "totals":{"plays":12,"playedMillis":3600000,"distinctTracks":8,
                       "distinctArtists":4,"distinctReleases":3},
             "days":[],"topTracks":[],"topArtists":[],"topReleases":[]}
        """
        const val USER_STATE = """
            {"digest":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
             "document":{"schema":"melodee-user-state/1",
               "favorites":[{"track":{"trackId":"t1"}},{"track":{"trackId":"t2"}}],
               "artistFavorites":[{"artist":{"artistId":"a1"}}],
               "playlists":[{"id":"p1"}]}}
        """
    }
}
