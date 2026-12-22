package org.melodee.android.playback

import androidx.media3.common.PlaybackException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.live.auth.NotSignedInException
import org.melodee.android.live.cache.AssetChangedException
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackFailureFactsMapperTest {
    @Test fun `an authentication cause is never mistaken for a bad track`() {
        val error = PlaybackException(
            "stream failed",
            IOException("credential", NotSignedInException()),
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )
        val facts = playbackFailureFacts(error)
        assertTrue(facts.authenticationFailure)
    }

    @Test fun `asset change and format codes retain their recovery meaning`() {
        val asset = playbackFailureFacts(
            PlaybackException(
                "changed",
                AssetChangedException("validator changed"),
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            ),
        )
        assertTrue(asset.assetChanged)

        val format = playbackFailureFacts(
            PlaybackException(
                "bad file",
                null,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            ),
        )
        assertTrue(format.formatOrDecoderFailure)
    }

    @Test fun `network io is transient and a missing file is permanent`() {
        val network = playbackFailureFacts(
            PlaybackException("offline", IOException("network"), PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED),
        )
        assertTrue(network.networkOrIoFailure)

        val missing = playbackFailureFacts(
            PlaybackException("gone", null, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND),
        )
        assertEquals(404, missing.httpStatus)
    }
}
