package org.melodee.android

import android.app.Activity
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import org.melodee.android.playback.PlaybackService
import org.melodee.core.voice.VoiceQuery

/**
 * Headless entry point for App Actions and legacy Assistant media intents.
 *
 * App Actions fulfillment can target an Activity only, while playback belongs to
 * [PlaybackService]. This shim binds a normal [MediaController], sends one search
 * request, and finishes before `onResume`, so it never flashes a UI. The service
 * keeps its one-player rule; the shim never owns a player or a queue.
 */
class VoicePlayDispatchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent
        if (incoming?.action != ACTION) {
            finish()
            return
        }
        val query = incoming.getStringExtra(SearchManager.QUERY)
            ?: incoming.getStringExtra(VoiceQuery.EXTRA_QUERY)
            ?: incoming.getStringExtra(Intent.EXTRA_TEXT)
        val extras = Bundle(incoming.extras ?: Bundle.EMPTY)
        runCatching { VoicePlayDispatcher.dispatch(applicationContext, query, extras) }
            .onFailure { Log.w("MelodeeVoice", "Voice dispatch could not start") }
        finish()
    }

    companion object {
        const val ACTION = "android.media.action.MEDIA_PLAY_FROM_SEARCH"
    }
}

/**
 * Process-scoped controller used only to hand a voice request to the session.
 *
 * Keeping it outside the Activity is necessary because a `Theme.NoDisplay`
 * Activity must finish before `onResume` returns. The controller is released a
 * few seconds after the commands are sent; releasing immediately could cancel
 * the session's asynchronous search resolution.
 */
private object VoicePlayDispatcher {
    private const val TAG = "MelodeeVoice"
    private const val RELEASE_DELAY_MS = 30_000L
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pending: ListenableFuture<MediaController>? = null

    fun dispatch(context: android.content.Context, query: String?, extras: Bundle) {
        val app = context.applicationContext
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        pending?.let { previous ->
            pending = null
            ignoreFailure { MediaController.releaseFuture(previous) }
        }
        pending = future
        future.addListener({
            mainHandler.post {
                val controller = runCatching { future.get() }.getOrNull()
                if (controller == null) {
                    Log.w(TAG, "Voice playback could not connect to the player")
                    release(future)
                    return@post
                }
                val item = MediaItem.Builder()
                    .setMediaId("melodee:voice")
                    .setRequestMetadata(
                        MediaItem.RequestMetadata.Builder()
                            .setSearchQuery(query.orEmpty())
                            .setExtras(extras)
                            .build(),
                    )
                    .build()
                runCatching {
                    controller.setMediaItems(listOf(item), 0, 0)
                    controller.prepare()
                    controller.play()
                }.onFailure {
                    Log.w(TAG, "Voice playback request was rejected")
                    release(future)
                }
                mainHandler.postDelayed({ release(future) }, RELEASE_DELAY_MS)
            }
        }, MoreExecutors.directExecutor())
    }

    private fun release(future: ListenableFuture<MediaController>) {
        if (pending === future) pending = null
        ignoreFailure { MediaController.releaseFuture(future) }
    }
}
