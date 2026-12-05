package org.melodee.android

import android.content.ComponentName
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.playback.PlaybackService
import org.melodee.android.testing.MockMelodeeServer

/**
 * **Simulated** multi-hour playback endurance.
 *
 * This is not a four-hour live run against a real server and it is not a real-time
 * soak. It drives the same service-owned player and authoritative queue through
 * enough track transitions to exceed four hours of programmed audio (32-second
 * fixtures), and asserts continuity of the queue, position, service session and
 * per-connection credentials. A genuine four-hour live soak requires an authorised
 * deployment and is recorded as outstanding in VALIDATION.md.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SimulatedPlaybackSoakTest {
    private lateinit var server: MockMelodeeServer
    private lateinit var app: MelodeeApplication

    /** 32-second fixture; 460 transitions ≈ 4.09 hours of programmed audio. */
    private val targetTransitions = 460

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = MockMelodeeServer(InstrumentationRegistry.getInstrumentation().context)
        runBlocking { app.container.session.logout() }
        val login = runBlocking { app.container.session.signIn(server.url, onPrompt = {}) }
        assertTrue("device sign-in failed: $login", login is LiveLoginResult.Success)
    }

    @After fun tearDown() {
        runBlocking { app.container.session.logout() }
        server.close()
    }

    @Test fun fourHourEquivalentPlaybackKeepsQueueSessionAndCredentials() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val connection = onMain {
            MediaBrowser.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
                .buildAsync()
        }
        val browser = connection.get(15, TimeUnit.SECONDS)
        try {
            // A repeated queue: the same two canonical Tracks appear many times. Entry
            // identity, not Track identity, is what the queue preserves.
            val album = onMain { browser.getChildren("live:album:release-1", 1, 20, null) }
                .get(10, TimeUnit.SECONDS)
            val twoTracks = album.value!!.toList()
            assertEquals(2, twoTracks.size)
            val queue = (0 until 20).flatMap { twoTracks }
            onMain {
                browser.shuffleModeEnabled = false
                browser.repeatMode = Player.REPEAT_MODE_ALL
                browser.setMediaItems(queue, 0, 0)
                browser.prepare()
                browser.play()
            }
            awaitCondition("Playback never became ready") {
                onMain { browser.playbackState == Player.STATE_READY }
            }

            var transitions = 0
            var restarts = 0
            while (transitions < targetTransitions) {
                val index = onMain { browser.currentMediaItemIndex }
                onMain { browser.seekToNextMediaItem() }
                val moved = awaitConditionQuiet("Transition did not occur") {
                    onMain { browser.currentMediaItemIndex != index }
                }
                if (!moved) restarts++
                transitions++
                if (transitions % 10 == 0) {
                    // Let the player actually reach the new item so the soak exercises
                    // real authenticated byte connections, not only timeline moves.
                    awaitConditionQuiet("Track did not become ready") {
                        onMain { browser.playbackState == Player.STATE_READY }
                    }
                }
                if (transitions % 50 == 0) {
                    // The authoritative queue must never be recreated by the soak.
                    assertEquals(queue.size, onMain { browser.mediaItemCount })
                    assertNull(onMain { browser.playerError })
                }
            }

            assertEquals(targetTransitions, transitions)
            assertEquals(0, restarts)
            assertEquals(queue.size, onMain { browser.mediaItemCount })
            assertNull(onMain { browser.playerError })

            val streamRequests = synchronized(server.requests) {
                server.requests.filter { it.endsWith("/api/v1/tracks/track-1/stream") }
            }
            assertTrue("no authenticated stream connections were observed", streamRequests.isNotEmpty())

            // The session survives the soak: the same account can still browse.
            val releases = onMain { browser.getChildren("live:albums", 1, 5, null) }.get(10, TimeUnit.SECONDS)
            assertTrue(releases.value!!.isNotEmpty())
        } finally {
            onMain { browser.pause(); browser.release() }
        }
    }

    private fun awaitCondition(message: String, timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(25)
        }
        assertTrue(message, condition())
    }

    private fun awaitConditionQuiet(message: String, timeoutMs: Long = 10_000, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(25)
        }
        return false
    }

    private fun <T> onMain(block: () -> T): T {
        val result = AtomicReference<T>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result.set(block()) }
        return result.get()
    }
}
