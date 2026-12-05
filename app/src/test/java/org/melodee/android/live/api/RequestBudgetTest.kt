package org.melodee.android.live.api

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Measures HTTP request counts and transferred bytes for representative flows.
 *
 * The numbers are deterministic fixture measurements, not live-server measurements.
 * They prove the shape of the migrated request graph: bounded first pages, one
 * request per cursor page, album detail that does not fan out per track, and
 * playback that needs no JSON call before bytes.
 */
class RequestBudgetTest {
    private lateinit var server: MockWebServer
    private lateinit var api: MelodeeApi
    private lateinit var origin: ServerOrigin
    private var bytes = 0L

    @Before fun setUp() {
        bytes = 0
        server = MockWebServer().apply { start() }
        origin = OriginPolicy.normalize(server.url("/").toString(), allowInsecureLoopback = true).getOrThrow()
        api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
    }

    @After fun tearDown() {
        server.shutdown()
    }

    @Test fun `a bounded home feed costs three requests and no full catalog download`() = runTest {
        server.dispatcher = jsonDispatcher { path, _ ->
            when (path) {
                "/api/v1/releases" -> releasePage(next = "r2", count = 8)
                else -> """{"items":[],"nextCursor":null}"""
            }
        }
        api.releases(origin, "token", 8, null)
        api.playlists(origin, "token", 8, null)
        api.recent(origin, "token", 8)
        assertEquals(3, server.requestCount)
        assertTrue("first page must be bounded, not the whole catalog", bytes < 20_000)
        report("home feed")
    }

    @Test fun `cursor paging costs one request per page and never a page number`() = runTest {
        server.dispatcher = jsonDispatcher { _, url ->
            when (url.queryParameter("cursor")) {
                null -> releasePage(next = "cursor-2", count = 25)
                "cursor-2" -> releasePage(next = null, count = 25)
                else -> """{"items":[],"nextCursor":null}"""
            }
        }
        val first = api.releases(origin, "token", 25, null)
        assertEquals("cursor-2", first.nextCursor)
        val second = api.releases(origin, "token", 25, first.nextCursor)
        assertNull(second.nextCursor)
        assertEquals(2, server.requestCount)
        assertEquals(25, first.items.size)
        assertEquals(25, second.items.size)
        val recorded = (0 until 2).map { server.takeRequest() }
        assertTrue(recorded.none { "page=" in it.path.orEmpty() })
        report("two cursor pages")
    }

    @Test fun `album detail is one request for the whole ordered membership list`() = runTest {
        server.dispatcher = jsonDispatcher { _, _ ->
            """
            {"id":"release-1","title":"Album","kind":"real","classification":"studio",
             "originalYear":2020,"revision":1,"mainArtist":{"id":"a","name":"Artist"},
             "tracks":[
               {"id":"m1","discNumber":1,"position":1,"isAddition":false,"track":{"id":"t1","title":"One"}},
               {"id":"m2","discNumber":1,"position":2,"isAddition":false,"track":{"id":"t2","title":"Two"}},
               {"id":"m3","discNumber":1,"position":3,"isAddition":false,"track":{"id":"t3","title":"Three"}}]}
            """
        }
        val detail = api.release(origin, "token", "release-1")
        assertEquals(3, detail.tracks.size)
        assertEquals(1, server.requestCount)
        report("album detail (3 tracks)")
    }

    @Test fun `grouped search is one request plus one per continued type`() = runTest {
        server.dispatcher = jsonDispatcher { _, _ ->
            """{"artists":[{"id":"a","name":"A"}],"releases":[],
                "tracks":[{"id":"t","title":"T","durationMs":1000,"favorite":false}],
                "nextCursors":{"artists":"ca","tracks":"ct"}}"""
        }
        val first = api.search(origin, "token", "A")
        api.search(origin, "token", "A", type = "artists", cursor = first.nextCursors.artists)
        api.search(origin, "token", "A", type = "tracks", cursor = first.nextCursors.tracks)
        assertEquals(3, server.requestCount)
        report("search all + 2 continuations")
    }

    @Test fun `one authenticated request publishes the play policy and page bound`() = runTest {
        server.dispatcher = jsonDispatcher { _, _ ->
            """{"apiVersion":"v1","serverVersion":"1.1.0","authentication":["bearer"],
                "maxPageSize":100,"rangeStreaming":true,"streamValidator":"sha256",
                "playPolicyRevision":1,"playMinimumPlayedMs":30000,
                "playMinimumFractionBasisPoints":5000}"""
        }
        val capabilities = api.capabilities(origin, "token")
        assertEquals(100, capabilities.maxPageSize)
        assertEquals(1, server.requestCount)
        report("capabilities")
    }

    @Test fun `starting playback needs no JSON request to mint a stream url`() = runTest {
        val url = api.streamUrl(origin, "track-1", "asset-1")
        assertEquals(0, server.requestCount)
        assertEquals("/api/v1/tracks/track-1/stream", url.encodedPath)
        assertEquals("asset-1", url.queryParameter("asset"))
        report("stream url resolution")
    }

    private fun releasePage(next: String?, count: Int): String {
        val items = (1..count).joinToString(",") { index ->
            """{"id":"release-$index","title":"Release $index","kind":"real",
                "classification":"studio","originalYear":2020,"revision":1,
                "mainArtist":{"id":"artist-$index","name":"Artist $index"}}"""
        }
        return """{"items":[$items],"nextCursor":${next?.let { "\"$it\"" } ?: "null"}}"""
    }

    private fun jsonDispatcher(build: (String, HttpUrl) -> String) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val url = request.requestUrl!!
            val body = build(url.encodedPath, url)
            bytes += body.toByteArray().size
            return MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(body)
        }
    }

    private fun report(flow: String) {
        println("[request-budget] $flow: requests=${server.requestCount} responseBytes=$bytes")
    }
}
