package org.melodee.android

import android.content.ComponentName
import android.os.SystemClock
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.playback.PlaybackService
import org.melodee.android.testing.MockMelodeeServer

/** Real service.player recovery against deterministic fixture failures. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PlaybackRecoveryDeviceTest {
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

    @Test fun a404TrackIsSkippedWithoutStoppingTheQueue() {
        server.responseOverride = { request ->
            if (request.requestUrl?.encodedPath == "/api/v1/tracks/track-1/stream") {
                MockResponse().setResponseCode(404)
            } else {
                null
            }
        }
        withQueue { browser ->
            awaitCondition("bad track was not skipped") {
                onMain {
                    browser.currentMediaItem?.mediaId == "live:track:track-2" &&
                        browser.isPlaying
                }
            }
            assertEquals(2, onMain { browser.mediaItemCount })
        }
    }

    @Test fun transient5xxRetriesTheSameTrack() {
        val requests = AtomicInteger()
        server.responseOverride = { request ->
            if (request.requestUrl?.encodedPath == "/api/v1/tracks/track-1/stream" &&
                requests.incrementAndGet() == 1
            ) {
                MockResponse().setResponseCode(503)
            } else {
                null
            }
        }
        withQueue { browser ->
            awaitCondition("transient stream did not recover on the same track") {
                onMain {
                    requests.get() >= 2 &&
                        browser.currentMediaItem?.mediaId == "live:track:track-1" &&
                        browser.isPlaying
                }
            }
            assertEquals(2, onMain { browser.mediaItemCount })
        }
    }

    @Test fun a416AssetChangeReloadsOnceAndKeepsTheTrack() {
        val requests = AtomicInteger()
        server.responseOverride = { request ->
            if (request.requestUrl?.encodedPath == "/api/v1/tracks/track-1/stream" &&
                requests.incrementAndGet() == 1
            ) {
                MockResponse().setResponseCode(416)
                    .addHeader("Content-Range", "bytes */1")
            } else {
                null
            }
        }
        withQueue { browser ->
            awaitCondition("asset change was not reloaded from the same track") {
                onMain {
                    requests.get() >= 2 &&
                        browser.currentMediaItem?.mediaId == "live:track:track-1" &&
                        browser.isPlaying
                }
            }
            // A wrong recovery policy would consume the queue and land on track-2.
            assertEquals("live:track:track-1", onMain { browser.currentMediaItem?.mediaId })
        }
    }

    @Test fun userPauseCancelsAPendingTransientRetry() {
        val requests = AtomicInteger()
        server.responseOverride = { request ->
            if (request.requestUrl?.encodedPath == "/api/v1/tracks/track-1/stream") {
                requests.incrementAndGet()
                MockResponse().setResponseCode(503)
            } else {
                null
            }
        }
        withQueue { browser ->
            awaitCondition("first failure did not surface") {
                onMain { browser.playerError != null }
            }
            // ExoPlayer's loader may retry a transport failure internally before the
            // service sees onPlayerError. Pause after that point, while our bounded
            // service retry is pending.
            val requestsAtPause = requests.get()
            onMain { browser.pause() }
            SystemClock.sleep(2_800)
            assertFalse(onMain { browser.playWhenReady })
            assertEquals("a paused service retry was still sent", requestsAtPause, requests.get())
            assertEquals(2, onMain { browser.mediaItemCount })
            assertEquals("live:track:track-1", onMain { browser.currentMediaItem?.mediaId })
        }
    }

    private fun withQueue(block: (MediaBrowser) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            val browser = browser()
            try {
                val items = twoTrackQueue(browser)
                onMain {
                    browser.setMediaItems(items, 0, 0)
                    browser.prepare()
                    browser.play()
                }
                block(browser)
            } finally {
                onMain { browser.pause(); browser.release() }
            }
        }
    }

    private fun twoTrackQueue(browser: MediaBrowser): List<androidx.media3.common.MediaItem> {
        val albums = onMain { browser.getChildren("live:albums", 1, 20, null) }.get(10, TimeUnit.SECONDS)
        return onMain {
            browser.getChildren(albums.value!!.first().mediaId, 1, 20, null)
        }.get(10, TimeUnit.SECONDS).value!!.take(2).toList()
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
