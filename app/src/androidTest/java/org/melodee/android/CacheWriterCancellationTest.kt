package org.melodee.android

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.live.prefetch.Media3TrackDownloader
import org.melodee.android.model.Artwork
import org.melodee.android.model.Track
import org.melodee.android.testing.MockMelodeeServer

/** Cancels a real CacheWriter against throttled fixture bytes. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class CacheWriterCancellationTest {
    private lateinit var server: MockMelodeeServer
    private lateinit var app: MelodeeApplication
    private lateinit var scope: CoroutineScope

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        server = MockMelodeeServer(InstrumentationRegistry.getInstrumentation().context)
        runBlocking { app.container.session.logout() }
        val login = runBlocking { app.container.session.signIn(server.url, onPrompt = {}) }
        assertTrue("device sign-in failed: $login", login is LiveLoginResult.Success)
    }

    @After fun tearDown() {
        server.responseOverride = null
        scope.cancel()
        runBlocking { app.container.session.logout() }
        server.close()
    }

    @Test fun cancelingASlowPrefetchAbortsTheCacheWriterPromptly() {
        val started = CountDownLatch(1)
        server.responseOverride = { request ->
            if (request.requestUrl?.encodedPath == "/api/v1/tracks/slow-track/stream") {
                started.countDown()
                server.audioStreamResponseForTest(request)
                    .throttleBody(1_024, 100, TimeUnit.MILLISECONDS)
            } else {
                null
            }
        }
        val track = Track(
            id = "slow-track",
            title = "Slow Track",
            artist = "Fixture",
            albumId = "album-1",
            albumTitle = "Fixture",
            durationMs = 240_000,
            artwork = Artwork.Local(0),
        )
        val downloader = Media3TrackDownloader(
            app.container.audioCache,
            app.container.session,
            allowInsecureLoopback = true,
        )
        var cancelNanos = 0L
        val job = scope.launch {
            downloader.download(track, 10L * 1_024 * 1_024) { }
        }
        assertTrue("prefetch never opened the stream", started.await(10, TimeUnit.SECONDS))
        Thread.sleep(150)
        cancelNanos = System.nanoTime()
        runBlocking {
            withTimeout(5_000) { job.cancelAndJoin() }
        }
        val elapsedMs = (System.nanoTime() - cancelNanos) / 1_000_000
        assertTrue("cancel took ${elapsedMs}ms", elapsedMs < 3_000)
        assertTrue(job.isCancelled)
    }
}
