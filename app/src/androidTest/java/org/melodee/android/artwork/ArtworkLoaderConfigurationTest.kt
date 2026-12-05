package org.melodee.android.artwork

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.SingletonImageLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Asserts the app actually installs the artwork pipeline rather than relying on a
 * default image loader:
 *
 * - one process-wide `ImageLoader` provided by `MelodeeApplication`;
 * - a bounded memory cache and a bounded disk cache;
 * - an artwork-specific disk directory, separate from the audio cache.
 */
@RunWith(AndroidJUnit4::class)
class ArtworkLoaderConfigurationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun theApplicationProvidesABoundedArtworkLoader() {
        val loader = SingletonImageLoader.get(context)
        val memoryCache = loader.memoryCache
        assertNotNull("no memory cache is configured", memoryCache)
        assertTrue((memoryCache?.maxSize ?: 0) > 0)

        val diskCache = loader.diskCache
        assertNotNull("no disk cache is configured", diskCache)
        assertEquals(
            ArtworkCachePolicy.DISK_CACHE_BYTES,
            diskCache?.maxSize,
        )
        val configured = diskCache?.directory?.toString().orEmpty()
        assertTrue(
            "artwork cache must live in its own directory, was: $configured",
            configured.contains(ArtworkCachePolicy.DISK_DIRECTORY),
        )
        assertTrue(
            "artwork cache must not be the audio cache directory",
            !configured.contains("audio-cache"),
        )
    }
}
