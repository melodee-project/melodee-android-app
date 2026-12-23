package org.melodee.android.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.R
import org.melodee.android.model.Artwork

@RunWith(AndroidJUnit4::class)
class CoverPlaceholderUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun localArtPlaceholderRendersInCoverWithoutCrashing() {
        compose.setContent {
            MelodeeTheme {
                Cover(
                    artwork = Artwork.Local(R.drawable.art_placeholder),
                    modifier = Modifier.size(64.dp),
                    description = "Placeholder cover",
                )
            }
        }
        compose.onNodeWithContentDescription("Placeholder cover").assertIsDisplayed()
    }
}
