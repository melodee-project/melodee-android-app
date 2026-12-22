package org.melodee.android.playback

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import java.io.IOException
import org.melodee.android.live.auth.NotSignedInException
import org.melodee.android.live.auth.ReauthenticationRequiredException
import org.melodee.android.live.cache.AssetChangedException
import org.melodee.core.playback.PlaybackFailureFacts

/**
 * Extracts transport/player facts without making a recovery decision. Never reads or
 * logs exception messages: an HTTP exception can carry a signed stream request URL.
 */
internal fun playbackFailureFacts(error: PlaybackException): PlaybackFailureFacts {
    var httpStatus: Int? = null
    var authentication = false
    var assetChanged = false
    var ioFailure = false
    val causes = ArrayList<Throwable>(4)
    var next: Throwable? = error
    while (next != null && causes.none { it === next }) {
        causes += next
        next = next.cause
    }
    for (cause in causes) {
        when (cause) {
            is HttpDataSource.InvalidResponseCodeException -> {
                if (httpStatus == null) httpStatus = cause.responseCode
            }
            is NotSignedInException, is ReauthenticationRequiredException -> authentication = true
            is AssetChangedException -> assetChanged = true
            is IOException -> ioFailure = true
        }
    }
    var formatFailure = false
    when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> Unit
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> if (httpStatus == null) httpStatus = 404
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> ioFailure = false
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> formatFailure = true
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> ioFailure = true

        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> formatFailure = true
    }
    return PlaybackFailureFacts(
        httpStatus = httpStatus,
        authenticationFailure = authentication,
        assetChanged = assetChanged,
        networkOrIoFailure = ioFailure,
        formatOrDecoderFailure = formatFailure,
    )
}
