package org.melodee.android.playback

/**
 * Guards listener-state work across account changes and library reloads.
 *
 * A request started for one account must not update another account. A full
 * library reload also makes a listener-state read stale (the new account data
 * will be fetched), while a successful local toggle from before the reload may
 * still be applied to the same account because the server accepted it.
 */
internal class ListenerRequestGeneration {
    private var accountEpoch = 0L
    private var libraryEpoch = 0L

    data class Token(val account: Long, val library: Long)

    fun accountChanged() {
        accountEpoch += 1
        libraryEpoch += 1
    }

    fun libraryReloaded() {
        libraryEpoch += 1
    }

    fun snapshot(): Token = Token(accountEpoch, libraryEpoch)

    fun isAccountCurrent(token: Token): Boolean = token.account == accountEpoch

    fun isCurrent(token: Token): Boolean =
        token.account == accountEpoch && token.library == libraryEpoch
}
