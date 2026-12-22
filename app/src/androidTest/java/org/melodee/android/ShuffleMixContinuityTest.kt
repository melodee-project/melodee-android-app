package org.melodee.android

import android.content.ComponentName
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.catalog.LiveMediaItems
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.model.QueueContext
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.playback.PlaybackService
import org.melodee.android.testing.MainLooperProbe
import org.melodee.android.testing.MockMelodeeServer

/** Service-owned Shuffle Mix paging over the real Media3 player and fixture transport. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class ShuffleMixContinuityTest {
    private lateinit var server: MockMelodeeServer
    private lateinit var app: MelodeeApplication

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = MockMelodeeServer(InstrumentationRegistry.getInstrumentation().context)
        runBlocking { app.container.session.logout() }
        val login = runBlocking { app.container.session.signIn(server.url, onPrompt = {}) }
        assertTrue("device sign-in failed: $login", login is LiveLoginResult.Success)
    }

    @After fun tearDown() {
        server.responseOverride = null
        runBlocking { app.container.session.logout() }
        server.close()
    }

    @Test fun pauseCancelsAnInFlightMixRefill() {
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.responseOverride = { request ->
            if (request.requestUrl?.encodedPath == "/api/v1/tracks/random") {
                requested.countDown()
                release.await(10, TimeUnit.SECONDS)
                page(listOf("extra-1"), next = null)
            } else {
                null
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            val browser = browser()
            try {
                startWithMix(browser, nextCursor = "fixture-next-page")
                assertTrue("service did not request the next page", requested.await(15, TimeUnit.SECONDS))
                onMain { browser.pause() }
                release.countDown()
                SystemClock.sleep(1_000)
                assertFalse(onMain { browser.playWhenReady })
                assertEquals(1, onMain { browser.mediaItemCount })
            } finally {
                release.countDown()
                onMain { browser.pause(); browser.release() }
            }
        }
    }

    @Test fun aLatePageResumesAnEndedServiceOwnedMix() {
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.responseOverride = { request ->
            when {
                request.requestUrl?.encodedPath == "/api/v1/tracks/random" -> {
                    requested.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    page(listOf("extra-1"), next = null)
                }
                isDelayedExtraStream(request) -> server.audioStreamResponseForTest(request)
                else -> null
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            val browser = browser()
            try {
                startWithMix(browser, nextCursor = "fixture-next-page")
                assertTrue("service did not request the next page", requested.await(15, TimeUnit.SECONDS))
                onMain { browser.seekTo(0, 31_400L) }
                awaitCondition("track never reached the end while a page was in flight") {
                    onMain { browser.playbackState == Player.STATE_ENDED }
                }
                assertTrue("ended playback lost play intent", onMain { browser.playWhenReady })
                release.countDown()
                awaitCondition("page was not appended after ended") {
                    onMain { browser.mediaItemCount == 2 }
                }
                awaitCondition("ended queue did not resume after the page arrived") {
                    onMain {
                        browser.currentMediaItem?.mediaId == "live:track:extra-1" &&
                            browser.isPlaying
                    }
                }
            } finally {
                release.countDown()
                onMain { browser.pause(); browser.release() }
            }
        }
    }

    @Test fun rapidSkipsTriggerRefillWhileBuffering() {
        val pageRequests = Collections.synchronizedList(mutableListOf<String?>())
        val secondPageRequested = CountDownLatch(1)
        server.responseOverride = { request ->
            when {
                request.requestUrl?.encodedPath == "/api/v1/tracks/random" -> {
                    val cursor = request.requestUrl?.queryParameter("cursor")
                    pageRequests += cursor
                    if (cursor == "fixture-next-page") {
                        page((1..20).map { "extra-$it" }, next = "page-2")
                    } else {
                        secondPageRequested.countDown()
                        page((21..22).map { "extra-$it" }, next = null)
                    }
                }
                isDelayedExtraStream(request) -> delayedStream(request, 3_000L)
                else -> null
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            val browser = browser()
            val probe = MainLooperProbe()
            try {
                startWithMix(browser, nextCursor = "fixture-next-page")
                awaitCondition("first page did not grow the queue") {
                    onMain { browser.mediaItemCount == 21 }
                }
                probe.start()
                onMain {
                    browser.seekTo(11, 0L)
                    browser.seekTo(12, 0L)
                }
                assertTrue(
                    "refill did not start while skipping into buffered tracks",
                    secondPageRequested.await(3, TimeUnit.SECONDS),
                )
                val playWhenReady = onMain { browser.playWhenReady }
                val buffering = onMain { browser.playbackState == Player.STATE_BUFFERING }
                val playing = onMain { browser.isPlaying }
                assertTrue("refill ran without listener play intent", playWhenReady)
                assertTrue("the test did not hold the skipped tracks in buffering", buffering)
                assertFalse(playing)
                assertTrue(pageRequests.contains("page-2"))
                val maxGap = probe.stop()
                android.util.Log.i("MelodeeTest", "rapid-skip main-looper max gap ${maxGap}ms")
                assertTrue("main looper stalled for ${maxGap}ms during rapid skip", maxGap < 750)
            } finally {
                probe.stop()
                onMain { browser.pause(); browser.release() }
            }
        }
    }

    @Test fun mixDisablesShuffleAtStartAndAppendsSafely() {
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.responseOverride = { request ->
            if (request.requestUrl?.encodedPath == "/api/v1/tracks/random") {
                requested.countDown()
                release.await(10, TimeUnit.SECONDS)
                page((1..2).map { "extra-$it" }, next = null)
            } else {
                null
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            val browser = browser()
            try {
                onMain { browser.shuffleModeEnabled = true }
                startWithMix(browser, nextCursor = "fixture-next-page")
                awaitCondition("starting a mix did not disable shuffle") {
                    onMain { !browser.shuffleModeEnabled }
                }
                assertTrue(requested.await(15, TimeUnit.SECONDS))
                onMain { browser.shuffleModeEnabled = true }
                release.countDown()
                awaitCondition("appended page did not land after the existing queue") {
                    onMain {
                        browser.mediaItemCount == 3 &&
                            actualOrder(browser) == listOf(0, 1, 2)
                    }
                }
            } finally {
                release.countDown()
                onMain { browser.pause(); browser.release() }
            }
        }
    }

    @Test fun serviceFetchesSuccessivePages() {
        val pages = Collections.synchronizedList(mutableListOf<String?>())
        server.responseOverride = { request ->
            if (request.requestUrl?.encodedPath == "/api/v1/tracks/random") {
                val cursor = request.requestUrl?.queryParameter("cursor")
                pages += cursor
                when (cursor) {
                    "fixture-next-page" -> page((1..2).map { "extra-$it" }, "page-2")
                    "page-2" -> page((3..4).map { "extra-$it" }, "page-3")
                    "page-3" -> page(listOf("extra-5"), null)
                    else -> page(emptyList(), null)
                }
            } else {
                null
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            val browser = browser()
            try {
                startWithMix(browser, nextCursor = "fixture-next-page")
                awaitCondition("service did not follow three continuation pages") {
                    onMain { browser.mediaItemCount == 6 }
                }
                assertTrue(pages.containsAll(listOf("fixture-next-page", "page-2", "page-3")))
            } finally {
                onMain { browser.pause(); browser.release() }
            }
        }
    }

    @Test fun emptyCursorPageAdvancesToNextCursor() {
        val pages = Collections.synchronizedList(mutableListOf<String?>())
        server.responseOverride = { request ->
            if (request.requestUrl?.encodedPath == "/api/v1/tracks/random") {
                val cursor = request.requestUrl?.queryParameter("cursor")
                pages += cursor
                when (cursor) {
                    // Only contains track-1, which is already queued, so added == 0.
                    "fixture-next-page" -> page(listOf("track-1"), "page-2")
                    "page-2" -> page(listOf("extra-1"), null)
                    else -> page(emptyList(), null)
                }
            } else {
                null
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            val browser = browser()
            try {
                startWithMix(browser, nextCursor = "fixture-next-page")
                awaitCondition("service did not advance past an empty cursor page") {
                    onMain { browser.mediaItemCount == 2 }
                }
                assertEquals(listOf("fixture-next-page", "page-2"), pages)
            } finally {
                onMain { browser.pause(); browser.release() }
            }
        }
    }

    private fun startWithMix(browser: MediaBrowser, nextCursor: String) {
        val initial = catalogItems(browser).first { it.mediaId == "live:track:track-1" }
        val mix = ShuffleMixState(
            source = ShuffleSource.EVERYTHING,
            minRating = 4,
            mode = ShuffleMixMode.SEEDED_CURSOR,
            seed = "fixture-seed",
            nextCursor = nextCursor,
        )
        val item = LiveMediaItems.withShuffleMix(
            LiveMediaItems.withQueueContext(initial, QueueContext.RADIO, "shuffle"),
            mix,
        )
        onMain {
            browser.setMediaItems(listOf(item), 0, 0)
            browser.prepare()
            browser.play()
        }
        awaitCondition("initial mix track did not start") {
            onMain { browser.isPlaying }
        }
    }

    private fun catalogItems(browser: MediaBrowser) = run {
        val albums = onMain { browser.getChildren("live:albums", 1, 20, null) }.get(10, TimeUnit.SECONDS)
        val tracks = onMain {
            browser.getChildren(albums.value!!.first().mediaId, 1, 20, null)
        }.get(10, TimeUnit.SECONDS)
        tracks.value!!.toList()
    }

    private fun browser(): MediaBrowser {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val connection = onMain {
            MediaBrowser.Builder(
                context,
                SessionToken(context, ComponentName(context, PlaybackService::class.java)),
            ).buildAsync()
        }
        return connection.get(15, TimeUnit.SECONDS)
    }

    private fun isDelayedExtraStream(request: RecordedRequest): Boolean {
        val path = request.requestUrl?.encodedPath ?: return false
        return path.startsWith("/api/v1/tracks/extra-") && path.endsWith("/stream")
    }

    private fun delayedStream(request: RecordedRequest, delayMs: Long): MockResponse =
        server.audioStreamResponseForTest(request)
            .setHeadersDelay(delayMs, TimeUnit.MILLISECONDS)

    private fun page(ids: List<String>, next: String?): MockResponse {
        val items = ids.joinToString(",") { id ->
            """{"id":"$id","title":"Track $id","durationMs":32000,"favorite":false}"""
        }
        val nextJson = next?.let { "\"$it\"" } ?: "null"
        return MockResponse().setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody("""{"items":[$items],"nextCursor":$nextJson}""")
    }

    private fun actualOrder(player: Player): List<Int> {
        val order = mutableListOf<Int>()
        val visited = HashSet<Int>()
        var index = player.currentTimeline.getFirstWindowIndex(player.shuffleModeEnabled)
        while (index != androidx.media3.common.C.INDEX_UNSET && visited.add(index) &&
            order.size < player.mediaItemCount
        ) {
            order += index
            index = player.currentTimeline.getNextWindowIndex(
                index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled,
            )
        }
        return order
    }

    private fun awaitCondition(message: String, timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue(message, condition())
    }

    private fun <T> onMain(block: () -> T): T {
        val result = AtomicReference<T>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result.set(block()) }
        return result.get()
    }
}
