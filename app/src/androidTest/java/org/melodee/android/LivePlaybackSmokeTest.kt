package org.melodee.android

import android.content.ComponentName
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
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
import org.melodee.android.catalog.LiveMediaItems
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.model.QueueContext
import org.melodee.android.model.ShuffleMixMode
import org.melodee.android.model.ShuffleMixState
import org.melodee.android.model.ShuffleSource
import org.melodee.android.testing.MockMelodeeServer
import org.melodee.android.playback.PlaybackService

@RunWith(AndroidJUnit4::class)
class LivePlaybackSmokeTest {
    private lateinit var server: MockMelodeeServer
    private lateinit var app: MelodeeApplication

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = MockMelodeeServer(InstrumentationRegistry.getInstrumentation().context)
        runBlocking { app.container.session.logout() }
        val login = runBlocking { app.container.session.signIn(server.url, onPrompt = {}) }
        assertTrue("device sign-in failed: $login", login is LiveLoginResult.Success)
        app.container.refreshServerInfo()
    }

    @After fun tearDown() {
        runBlocking { app.container.session.logout() }
        server.close()
    }

    @Test fun liveAlbumPlaysThroughBrowserAndSharedSession() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val connection = onMain {
                MediaBrowser.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
                    .buildAsync()
            }
            val browser = connection.get(15, TimeUnit.SECONDS)
            try {
                val root = onMain { browser.getLibraryRoot(null) }.get(10, TimeUnit.SECONDS)
                assertEquals(LibraryResult.RESULT_SUCCESS, root.resultCode)
                assertEquals("live:root", root.value!!.mediaId)
                val albums = onMain { browser.getChildren("live:albums", 1, 20, null) }.get(10, TimeUnit.SECONDS)
                assertEquals(listOf("live:album:release-1"), albums.value!!.map { it.mediaId })
                val tracks = onMain { browser.getChildren("live:album:release-1", 1, 20, null) }.get(10, TimeUnit.SECONDS)
                assertEquals(2, tracks.value!!.size)
                assertTrue(tracks.value!!.all { it.mediaMetadata.isPlayable == true })

                awaitCondition("Server capabilities did not advertise explicit presence") {
                    app.container.serverInfo.value.nativePlaybackPresence
                }
                onMain {
                    browser.setMediaItems(tracks.value!!.toList(), 0, 0)
                    browser.prepare()
                    browser.play()
                }
                awaitCondition("Live signed audio never reached active playback") {
                    onMain { browser.playbackState == Player.STATE_READY && browser.currentPosition > 100 }
                }
                assertNull(onMain { browser.playerError })
                assertEquals("Solar Wind", onMain { browser.mediaMetadata.title.toString() })
                assertEquals(2, onMain { browser.mediaItemCount })
                awaitCondition("Playback did not report explicit presence") {
                    synchronized(server.requests) {
                        server.requests.contains("PUT /api/v1/playback/presence")
                    }
                }
            } finally {
                onMain { browser.pause(); browser.release() }
            }
        }
    }

    @Test fun shuffleMixQueueRefillsFromTheService() {
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitCondition("Fixture server did not advertise paged Shuffle Mix") {
                app.container.serverInfo.value.seededRandomPaging &&
                    app.container.serverInfo.value.mixFilters
            }
            server.responseOverride = { request ->
                if (request.requestUrl?.encodedPath == "/api/v1/tracks/random") {
                    okhttp3.mockwebserver.MockResponse().setResponseCode(200)
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"items":[{"id":"refill-1","title":"Refill","durationMs":32000,"favorite":false}],"nextCursor":null}""")
                } else {
                    null
                }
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
                val albums = onMain {
                    browser.getChildren("live:albums", 1, 20, null)
                }.get(10, TimeUnit.SECONDS)
                val tracks = onMain {
                    browser.getChildren(albums.value!!.first().mediaId, 1, 20, null)
                }.get(10, TimeUnit.SECONDS)
                val mix = ShuffleMixState(
                    source = ShuffleSource.EVERYTHING,
                    minRating = 4,
                    mode = ShuffleMixMode.SEEDED_CURSOR,
                    seed = "fixture-seed",
                    nextCursor = "fixture-next-page",
                )
                val initial = LiveMediaItems.withShuffleMix(
                    LiveMediaItems.withQueueContext(
                        tracks.value!!.first(),
                        QueueContext.RADIO,
                        "shuffle",
                    ),
                    mix,
                )

                onMain {
                    browser.setMediaItems(listOf(initial), 0, 0)
                    browser.prepare()
                    browser.play()
                }

                awaitCondition("The service did not refill the Shuffle Mix queue") {
                    onMain { browser.mediaItemCount >= 2 }
                }
                awaitCondition("The service did not request the next mix page") {
                    synchronized(server.requests) {
                        server.requests.contains("GET /api/v1/tracks/random")
                    }
                }
                assertEquals(
                    "Refill",
                    onMain { browser.getMediaItemAt(1).mediaMetadata.title.toString() },
                )
            } finally {
                onMain { browser.pause(); browser.release() }
            }
        }
    }

    private fun awaitCondition(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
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
