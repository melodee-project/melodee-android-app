package org.melodee.android.live.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamIdentityTest {
    private fun identity(
        trackId: String = "0193b0f2-0000-7000-8000-000000000001",
        assetId: String = "0193b0f2-0000-7000-8000-0000000000aa",
        digest: String = "abc123",
        format: String = "flac",
        account: String = "account-1",
    ) = StreamIdentity(
        serverId = "https://music.example",
        accountId = account,
        trackId = trackId,
        assetId = assetId,
        assetDigest = digest,
        format = format,
    )

    @Test
    fun `media uri round-trips without any secret`() {
        val original = identity()
        val uri = original.mediaUri()
        assertFalse(uri.contains("token", ignoreCase = true))
        assertFalse(uri.contains("Bearer", ignoreCase = true))
        // The server id is part of the identity but carries no credential.
        assertTrue(uri.startsWith("melodee://track/"))
        assertEquals(original, StreamIdentity.parse(uri))
        assertTrue(StreamIdentity.isMediaUri(uri))
    }

    @Test
    fun `a missing asset means the current preferred asset`() {
        val preferred = identity(assetId = "")
        val uri = preferred.mediaUri()
        assertFalse(uri.contains("asset="))
        assertEquals(preferred, StreamIdentity.parse(uri))
        assertTrue(StreamIdentity.isMediaUri(uri))
        assertNull(StreamIdentity.parse("melodee://track/abc?sid=https%3A%2F%2Fmusic.example"))
        assertNull(StreamIdentity.parse("https://music.example/api/v1/tracks/abc/stream"))
        assertFalse(StreamIdentity.isMediaUri("https://music.example/api/v1/tracks/abc/stream"))
    }

    @Test
    fun `cache identity changes with account, asset, digest and representation`() {
        val base = identity()
        assertNotEquals(base.cacheKey(), identity(account = "account-2").cacheKey())
        assertNotEquals(base.cacheKey(), identity(assetId = "other-asset").cacheKey())
        assertNotEquals(base.cacheKey(), identity(digest = "other-digest").cacheKey())
        assertNotEquals(base.cacheKey(), identity(format = "mp3").cacheKey())
        // The same identity in a new process yields the same key.
        assertEquals(base.cacheKey(), identity().cacheKey())
        assertTrue(base.cacheKey().startsWith("audio-v1-"))
    }

    @Test
    fun `the published digest becomes a strong validator`() {
        assertEquals("\"sha256:abc123\"", identity().validator)
        assertNull(identity(digest = "").validator)
    }

    @Test
    fun `ids containing reserved characters are encoded and recovered`() {
        val tricky = identity(trackId = "track/with space&and=equals")
        assertEquals(tricky, StreamIdentity.parse(tricky.mediaUri()))
    }
}
