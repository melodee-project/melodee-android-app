package org.melodee.android.artwork

import java.io.File
import java.nio.file.Files
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Verifies the artwork HTTP cache contract the image pipeline depends on:
 * `max-age` reuse, `no-store`, `If-None-Match`/`304` revalidation and changed
 * validators.
 *
 * This exercises the OkHttp HTTP cache with the exact headers the Melodee artwork
 * routes emit. It is deterministic fixture evidence, not a live-server measurement.
 */
class ArtworkHttpCacheContractTest {
    private lateinit var server: MockWebServer
    private lateinit var cacheDirectory: File
    private lateinit var client: OkHttpClient
    private var requests = 0
    private val ifNoneMatch = mutableListOf<String?>()

    @Before fun setUp() {
        requests = 0
        ifNoneMatch.clear()
        cacheDirectory = Files.createTempDirectory("artwork-http-cache").toFile()
        client = OkHttpClient.Builder()
            .cache(Cache(cacheDirectory, 4L * 1024 * 1024))
            .build()
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests++
                    ifNoneMatch += request.getHeader("If-None-Match")
                    val path = request.requestUrl?.encodedPath.orEmpty()
                    return when {
                        path.contains("fresh") -> png("public, max-age=300", "\"v1\"")

                        path.contains("private") -> png("private, no-store", "\"v1\"")

                        path.contains("stale") ->
                            if (request.getHeader("If-None-Match") == "\"v1\"") {
                                MockResponse().setResponseCode(304).addHeader("ETag", "\"v1\"")
                            } else {
                                png("public, max-age=0, must-revalidate", "\"v1\"")
                            }

                        path.contains("changing") ->
                            if (request.getHeader("If-None-Match") == "\"v1\"") {
                                png("public, max-age=0, must-revalidate", "\"v2\"", body = "NEW")
                            } else {
                                png("public, max-age=0, must-revalidate", "\"v1\"", body = "OLD")
                            }

                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            start()
        }
    }

    @After fun tearDown() {
        server.shutdown()
        cacheDirectory.deleteRecursively()
    }

    @Test fun freshArtworkIsServedFromCacheWithoutANetworkRequest() {
        val url = server.url("/api/v1/artworks/release/fresh").toString()
        assertEquals("IMG", body(url))
        assertEquals("IMG", body(url))
        assertEquals(1, requests)
    }

    @Test fun noStoreArtworkIsNeverCached() {
        val url = server.url("/api/v1/artworks/playlist/private").toString()
        body(url)
        body(url)
        assertEquals(2, requests)
    }

    @Test fun staleArtworkIsRevalidatedAndItsBytesAreReused() {
        val url = server.url("/api/v1/artworks/release/stale").toString()
        assertEquals("IMG", body(url))
        assertEquals("IMG", body(url))
        assertEquals(2, requests)
        assertEquals("\"v1\"", ifNoneMatch.last())
    }

    @Test fun changedValidatorReturnsTheNewBytes() {
        val url = server.url("/api/v1/artworks/release/changing").toString()
        assertEquals("OLD", body(url))
        assertEquals("NEW", body(url))
        assertEquals(2, requests)
        assertEquals("\"v1\"", ifNoneMatch.last())
    }

    private fun body(url: String): String = client.newCall(Request.Builder().url(url).build()).execute().use {
        assertTrue("unexpected status ${it.code}", it.isSuccessful)
        it.body.string()
    }

    private fun png(cacheControl: String, etag: String, body: String = "IMG"): MockResponse = MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "image/png")
        .addHeader("Cache-Control", cacheControl)
        .addHeader("ETag", etag)
        .setBody(body)
}
