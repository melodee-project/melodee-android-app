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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.playback.PlaybackService
import org.melodee.android.testing.MockMelodeeServer

/**
 * Physical/device test for the explicit presence lifecycle.
 *
 * The fixture server advertises a deliberately short scrobble threshold so the
 * service can exercise the threshold milestone and then a skip in a few seconds.
 * This is deterministic fixture evidence, not a live-server qualification.
 */
@RunWith(AndroidJUnit4::class)
class PresenceLifecycleTest {
    private lateinit var server: MockMelodeeServer
    private lateinit var app: MelodeeApplication

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = MockMelodeeServer(
            InstrumentationRegistry.getInstrumentation().context,
            playMinimumPlayedMs = 1_000,
            playMinimumFractionBasisPoints = 100,
        )
        runBlocking { app.container.session.logout() }
        val login = runBlocking { app.container.session.signIn(server.url, onPrompt = {}) }
        assertTrue("device sign-in failed: $login", login is LiveLoginResult.Success)
        app.container.refreshServerInfo()
    }

    @After fun tearDown() {
        runBlocking { app.container.session.logout() }
        server.close()
    }

    @Test fun thresholdPresenceAndCompletionAreReported() {
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitCondition("Play policy was not refreshed from the fixture server") {
                app.container.playPolicy.value.minimumPlayedMs == 1_000L &&
                    app.container.serverInfo.value.nativePlaybackPresence
            }
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val connection = onMain {
                MediaBrowser.Builder(
                    context,
                    SessionToken(context, ComponentName(context, PlaybackService::class.java)),
                ).buildAsync()
            }
            val browser = connection.get(15, TimeUnit.SECONDS)
            try {
                val root = onMain { browser.getLibraryRoot(null) }.get(10, TimeUnit.SECONDS)
                assertTrue(root.value != null)
                val albums = onMain {
                    browser.getChildren("live:albums", 1, 20, null)
                }.get(10, TimeUnit.SECONDS)
                val tracks = onMain {
                    browser.getChildren(albums.value!!.first().mediaId, 1, 20, null)
                }.get(10, TimeUnit.SECONDS)
                assertTrue(tracks.value!!.size >= 2)

                onMain {
                    browser.setMediaItems(tracks.value!!.toList(), 0, 0)
                    browser.prepare()
                    browser.play()
                }
                awaitCondition("Playback never started") {
                    onMain { browser.playbackState == Player.STATE_READY && browser.currentPosition > 100 }
                }
                awaitCondition("Threshold presence was not reported") {
                    synchronized(server.presencePuts) {
                        server.presencePuts.any { body ->
                            runCatching { JSONObject(body).getLong("playedMs") }
                                .getOrDefault(0L) >= 1_000L
                        }
                    }
                }

                val beforeSkip = synchronized(server.presencePuts) {
                    server.presencePuts.mapNotNull { body ->
                        runCatching { JSONObject(body).getString("playbackId") }.getOrNull()
                    }.toSet()
                }
                onMain { browser.seekToNextMediaItem() }

                // Presence is coalesced: the new occurrence's PUT replaces and
                // tombstones the previous playbackId, so an explicit DELETE is
                // optional when it has already been superseded.
                awaitCondition("Presence was not cleared or replaced after the skip") {
                    synchronized(server.requests) {
                        server.requests.contains("DELETE /api/v1/playback/presence")
                    } || synchronized(server.presencePuts) {
                        server.presencePuts.any { body ->
                            val id = runCatching { JSONObject(body).getString("playbackId") }.getOrNull()
                            id != null && id !in beforeSkip
                        }
                    }
                }
                awaitCondition("The terminal play was not reported") {
                    synchronized(server.requests) {
                        server.requests.contains("POST /api/v1/plays")
                    }
                }
            } finally {
                onMain { browser.pause(); browser.release() }
            }
        }
    }

    private fun awaitCondition(message: String, timeoutMillis: Long = 20_000, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        assertTrue(message, condition())
    }

    private fun <T> onMain(block: () -> T): T {
        val result = AtomicReference<T>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result.set(block()) }
        return result.get()
    }
}
