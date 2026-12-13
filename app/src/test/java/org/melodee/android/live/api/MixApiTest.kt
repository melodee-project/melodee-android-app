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

class MixApiTest {
    private lateinit var server: MockWebServer
    private lateinit var origin: ServerOrigin
    private lateinit var api: MelodeeApi

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        origin = OriginPolicy.normalize(server.url("/").toString(), allowInsecureLoopback = true).getOrThrow()
        api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
    }

    @After fun tearDown() {
        server.shutdown()
    }

    @Test fun `random mix sends every filter the server supports`() = runTest {
        server.enqueue(json("""{"items":[],"nextCursor":null}"""))
        api.randomTracks(
            origin = origin,
            accessToken = "token",
            limit = 50,
            favoriteOnly = true,
            minRating = 4,
            ratingSource = "community",
            minCommunityRatingCount = 3,
            excludeDisliked = true,
            excludeDislikedReleases = true,
            excludeDislikedArtists = true,
        )
        val request = server.takeRequest()
        assertEquals("/api/v1/tracks/random", request.requestUrl!!.encodedPath)
        assertEquals("50", request.requestUrl!!.queryParameter("limit"))
        assertEquals("true", request.requestUrl!!.queryParameter("favoriteOnly"))
        assertEquals("4", request.requestUrl!!.queryParameter("minRating"))
        assertEquals("community", request.requestUrl!!.queryParameter("ratingSource"))
        assertEquals("3", request.requestUrl!!.queryParameter("minCommunityRatingCount"))
        assertEquals("true", request.requestUrl!!.queryParameter("excludeDisliked"))
        assertTrue(request.path.orEmpty().contains("excludeDislikedReleases"))
        assertTrue(request.path.orEmpty().contains("excludeDislikedArtists"))
    }

    @Test fun `mql execution is a read-only post with the supplied query`() = runTest {
        server.enqueue(json("""{"items":[{"id":"t1","title":"Song","favorite":false}],"nextCursor":null}"""))
        val result = api.mqlExecute(origin, "token", "preference.rating >= 4", 25)
        assertEquals("t1", result.items.single().id)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/mql/execute", request.requestUrl!!.encodedPath)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"query\":\"preference.rating >= 4\""))
        assertTrue(body.contains("\"limit\":25"))
        assertEquals("Bearer token", request.getHeader("Authorization"))
    }

    @Test fun `favorite releases reads its own canonical page`() = runTest {
        server.enqueue(json("""{"items":[{"id":"r1","title":"Release","kind":"album","classification":"studio","originalYear":2024,"revision":1,"mainArtist":{"id":"a1","name":"Artist"}}],"nextCursor":null}"""))
        val page = api.favoriteReleases(origin, "token", 25)
        assertEquals("r1", page.items.single().id)
        val request = server.takeRequest()
        assertEquals("/api/v1/favorites/releases", request.requestUrl!!.encodedPath)
        assertEquals("25", request.requestUrl!!.queryParameter("limit"))
    }

    @Test fun `playlist import creates a private static playlist idempotently`() = runTest {
        server.enqueue(json("""{"playlistId":"p1","revision":1,"entriesWritten":1,"replayed":false}"""))
        val result = api.importPlaylist(
            origin,
            "token",
            PlaylistImportRequestDto(
                mode = "create",
                idempotencyKey = "idem-1",
                playlist = PlaylistCreateDto(title = "Road Test"),
                entries = listOf(PlaylistImportEntryDto(trackId = "t1")),
            ),
        )
        assertEquals("p1", result.playlistId)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/playlists/import", request.requestUrl!!.encodedPath)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"mode\":\"create\""))
        assertTrue(body.contains("\"idempotencyKey\":\"idem-1\""))
        assertTrue(body.contains("\"trackId\":\"t1\""))
        assertTrue(body.contains("\"visibility\":\"private\""))
    }

    @Test fun `adding an existing playlist entry is revision guarded`() = runTest {
        server.enqueue(json("""{"revision":2,"entryId":"e1"}"""))
        val result = api.addPlaylistEntry(origin, "token", "p1", revision = 1, trackId = "t1")
        assertEquals(2, result.revision)
        val request = server.takeRequest()
        assertEquals("/api/v1/playlists/p1/entries", request.requestUrl!!.encodedPath)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"revision\":1"))
        assertTrue(body.contains("\"trackId\":\"t1\""))
    }

    private fun json(body: String) = MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "application/json")
        .setBody(body.trimIndent())
}
