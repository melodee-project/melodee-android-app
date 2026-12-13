package org.melodee.android.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceControllerPolicyTest {
    @Test
    fun `supported assistant packages may drive playback`() {
        assertTrue(VoiceControllerPolicy.isKnownVoicePackage("com.google.android.googlequicksearchbox"))
        assertTrue(VoiceControllerPolicy.isKnownVoicePackage("com.google.android.apps.bard"))
        assertTrue(VoiceControllerPolicy.isKnownVoicePackage("com.google.android.carassistant"))
    }

    @Test
    fun `arbitrary packages remain rejected`() {
        assertFalse(VoiceControllerPolicy.isKnownVoicePackage("com.example.remote"))
        assertFalse(VoiceControllerPolicy.isKnownVoicePackage("com.android.systemui"))
        assertFalse(VoiceControllerPolicy.isKnownVoicePackage(""))
    }
}
