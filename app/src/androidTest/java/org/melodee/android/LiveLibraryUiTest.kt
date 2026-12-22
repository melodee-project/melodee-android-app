package org.melodee.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.live.auth.LiveLoginResult
import org.melodee.android.testing.MockMelodeeServer

@RunWith(AndroidJUnit4::class)
class LiveLibraryUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private lateinit var server: MockMelodeeServer
    private lateinit var app: MelodeeApplication

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = MockMelodeeServer(InstrumentationRegistry.getInstrumentation().context)
        runBlocking { app.container.session.logout() }
        val result = runBlocking { app.container.session.signIn(server.url, onPrompt = {}) }
        assertTrue("device sign-in failed: $result", result is LiveLoginResult.Success)
    }

    @After fun tearDown() {
        runBlocking { app.container.session.logout() }
        server.close()
    }

    @Test fun connectedLibraryRendersOnPhone() {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Northern Lights").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText("Northern Lights").assertExists()
        assertTrue(compose.onAllNodesWithText("Melodee").fetchSemanticsNodes().isNotEmpty())

        runBlocking { app.container.session.logout() }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Sign in to Melodee").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        assertTrue(compose.onAllNodesWithText(server.url.trimEnd('/')).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun searchTrackRowDoesNotUseProductNameAsArtist() {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Northern Lights").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText("Search").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNode(hasSetTextAction()).performTextInput("Aurora")
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Solar Wind").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        // A bare TrackDto has no artist/release fields. The supporting line must be
        // absent, not the product name or a fabricated artist.
        assertTrue(
            "a bare track summary must not render the product name as its artist",
            compose.onAllNodesWithText("Melodee").fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty(),
        )
        assertTrue(compose.onAllNodesWithText("Solar Wind").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty())
    }

    @Test fun homeStatsLoadAndRefreshFromServer() {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Northern Lights").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("At a glance"))
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Your server").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() &&
                compose.onAllNodesWithText("Your listening · last 30 days").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText("135").assertExists()
        compose.onNodeWithText("12").assertExists()

        val before = statsRequestCount()
        compose.onNodeWithContentDescription("Refresh statistics").performClick()
        compose.waitUntil(10_000) { statsRequestCount() >= before + 3 }
        compose.onNodeWithText("Your server").assertExists()
    }

    @Test fun settingsOpenedFromTheAccountShortcutThenHomeTabReturnsHome() {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Northern Lights").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithContentDescription("Open settings").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Make yourself at home.").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText("Home").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Find your moment.").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText("Find your moment.").assertExists()
        assertTrue(
            "Settings must not remain on screen after the Home tab tap",
            compose.onAllNodesWithText("Make yourself at home.").fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty(),
        )
    }

    @Test fun longPressTrackOpensTrackActions() {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Northern Lights").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText("Search").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNode(hasSetTextAction()).performTextInput("Aurora")
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Solar Wind").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText("Solar Wind").performTouchInput { longClick() }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Track actions").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText("Track actions").assertExists()
        compose.onNodeWithText("Add to playlist").assertExists()
    }

    @Test fun nowPlayingFitsOnPhoneWithRatingOnTheActionLine() {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Northern Lights").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText("Search").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNode(hasSetTextAction()).performTextInput("Solar Wind")
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Songs").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Solar Wind").fetchSemanticsNodes(atLeastOneRootRequired = false).size >= 2
        }
        // The editable field is the first "Solar Wind" node; the lazy result row
        // is the next one.
        compose.onAllNodesWithText("Solar Wind")[1].performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("mini-player").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithTag("mini-player").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Up next").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        // The navigation transition may still be settling after "Up next" enters
        // the semantics tree. Wait for the authoritative on-screen assertion rather
        // than treating existence as visibility; the final assertions are unchanged.
        compose.waitUntil(10_000) {
            runCatching { compose.onNodeWithText("Up next").assertIsDisplayed() }.isSuccess
        }

        // Every control is on screen without a scroll gesture on a phone.
        compose.onNodeWithText("Up next").assertIsDisplayed()
        compose.onNodeWithText("Streaming from your Melodee server").assertIsDisplayed()

        // The 1-5 rating shares the favorite/dislike/pin line and sits to its right.
        val actions = compose.onNodeWithContentDescription("Add to favorites").getUnclippedBoundsInRoot()
        val rating = compose.onNodeWithContentDescription("Rate 1 stars").getUnclippedBoundsInRoot()
        assertTrue(
            "the star rating must overlap the like/dislike/pin line vertically",
            rating.top < actions.bottom && actions.top < rating.bottom,
        )
        assertTrue("the star rating must sit to the right of the action icons", actions.right < rating.left)
    }

    private fun statsRequestCount(): Int = synchronized(server.requests) {
        server.requests.count {
            it == "GET /api/v1/stats/catalog" ||
                it == "GET /api/v1/stats/listening" ||
                it == "GET /api/v1/user-state/export"
        }
    }
}
