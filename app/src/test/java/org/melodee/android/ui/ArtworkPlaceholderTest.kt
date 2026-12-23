package org.melodee.android.ui

import android.graphics.drawable.VectorDrawable
import androidx.core.content.ContextCompat
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtworkPlaceholderTest {
    @Test
    fun `art_placeholder is a VectorDrawable supported by Compose painterResource`() {
        val context = RuntimeEnvironment.getApplication()
        val drawable = ContextCompat.getDrawable(context, R.drawable.art_placeholder)
        assertTrue(
            "Compose painterResource rejects <shape> XML drawables; art_placeholder must be a VectorDrawable, was ${drawable?.javaClass?.name}",
            drawable is VectorDrawable,
        )
    }
}
