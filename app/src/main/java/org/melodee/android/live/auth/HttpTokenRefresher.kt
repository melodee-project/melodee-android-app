package org.melodee.android.live.auth

import org.melodee.android.live.api.MelodeeApi
import org.melodee.android.live.api.OriginPolicy
import org.melodee.android.live.api.SessionRefreshResult
import org.melodee.core.auth.Credential
import org.melodee.core.auth.CredentialKind
import org.melodee.core.auth.CredentialRotator
import org.melodee.core.auth.ReauthenticationReason
import org.melodee.core.auth.RotationResult

/**
 * HTTP adapter for `POST /api/v1/auth/refresh`.
 *
 * Only rotating session credentials reach this class. Ambiguity is classified
 * conservatively: after request bytes may have reached the server, a lost
 * response never becomes a retry of the same rotating credential, because the
 * server revokes the family when a rotated value is presented again.
 */
class HttpTokenRefresher(
    private val api: MelodeeApi,
    private val allowInsecureLoopback: Boolean,
) : CredentialRotator {
    override suspend fun rotate(credential: Credential): RotationResult {
        require(credential.kind == CredentialKind.SESSION) {
            "Device authorization credentials are not eligible for /api/v1/auth/refresh"
        }
        val origin = OriginPolicy.normalize(credential.account.serverId, allowInsecureLoopback).getOrElse {
            return RotationResult.OutcomeUnknown
        }
        return when (val result = api.refreshSession(origin, credential.accessToken)) {
            is SessionRefreshResult.Success -> {
                if (result.accountId != null && result.accountId != credential.account.accountId) {
                    // A refresh must never install credentials for another account.
                    RotationResult.OutcomeUnknown
                } else if (result.accessToken.isBlank() ||
                    result.rotateAtMillis <= 0 ||
                    result.sessionExpiresAtMillis <= 0
                ) {
                    RotationResult.OutcomeUnknown
                } else {
                    RotationResult.Accepted(
                        accessToken = result.accessToken,
                        rotateAtMillis = result.rotateAtMillis,
                        sessionExpiresAtMillis = result.sessionExpiresAtMillis,
                    )
                }
            }

            is SessionRefreshResult.Failure -> failure(result)
            is SessionRefreshResult.Network -> if (result.requestWritten) {
                RotationResult.OutcomeUnknown
            } else {
                RotationResult.Retryable()
            }
        }
    }

    private fun failure(result: SessionRefreshResult.Failure): RotationResult = when {
        result.statusCode == 401 -> RotationResult.Rejected(reasonFor(result.code, result.message))
        result.statusCode == 403 -> RotationResult.Rejected(ReauthenticationReason.REVOKED)
        result.statusCode == 429 -> RotationResult.Retryable()
        result.statusCode >= 500 -> RotationResult.OutcomeUnknown
        result.requestWritten -> RotationResult.OutcomeUnknown
        else -> RotationResult.Retryable()
    }

    /**
     * Every `401` from the current server uses one machine code, so the reason is
     * classified from the message text as a best effort only. The behaviour is the
     * same for all of them: stop using the credential and re-authenticate.
     */
    private fun reasonFor(code: String, message: String): ReauthenticationReason {
        val haystack = "${code.lowercase()} ${message.lowercase()}"
        return when {
            "disabled" in haystack || "suspended" in haystack -> ReauthenticationReason.ACCOUNT_DISABLED
            "expire" in haystack || "family" in haystack -> ReauthenticationReason.ROTATION_EXPIRED
            else -> ReauthenticationReason.REVOKED
        }
    }
}
