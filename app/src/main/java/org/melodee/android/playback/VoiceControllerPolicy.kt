package org.melodee.android.playback

import androidx.media3.session.MediaSession

/**
 * The external assistant packages allowed to drive media playback.
 *
 * Media3 marks some system controllers as trusted, but a voice assistant can
 * arrive as an ordinary controller. Rejecting it makes "play ... on Melodee"
 * silently fail; accepting every package would expose playback to any app.
 * These packages are the supported media-assistant surfaces (Google app /
 * Assistant, Gemini, and the automotive assistant) and receive player commands
 * only, never library browse commands. Every media identity they submit is still
 * resolved against the authenticated catalog; arbitrary URIs are never played.
 */
internal object VoiceControllerPolicy {
    private val packages = setOf(
        "com.google.android.googlequicksearchbox", // Google app / Assistant / Gemini
        "com.google.android.apps.bard", // Gemini app
        "com.google.android.apps.googleassistant", // standalone Assistant where installed
        "com.google.android.carassistant", // Assistant on Android Automotive
    )

    fun isKnownVoiceController(controller: MediaSession.ControllerInfo): Boolean =
        isKnownVoicePackage(controller.packageName)

    internal fun isKnownVoicePackage(packageName: String): Boolean = packageName in packages
}
