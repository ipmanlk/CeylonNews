package xyz.navinda.ceylonnews.ui.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.paging.CombinedLoadStates
import androidx.paging.LoadState
import androidx.paging.LoadStates
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The end-of-feed footer offers older pages and reports exhaustion. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeFooterTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `end of feed offers older stories and reports the tap`() {
        var tapped = false
        composeRule.setContent {
            HomeFooter(
                loadState = ended(),
                itemCount = 12,
                onRetry = {},
                onLoadOlder = { tapped = true }
            )
        }

        composeRule.onNodeWithText("Load older stories").assertIsDisplayed().performClick()

        assertTrue(tapped)
    }

    @Test
    fun `an exhausted source says there are no older stories`() {
        composeRule.setContent {
            HomeFooter(
                loadState = ended(),
                itemCount = 12,
                onRetry = {},
                onLoadOlder = {},
                archiveExhausted = true
            )
        }

        composeRule.onNodeWithText("No older stories from this source").assertIsDisplayed()
    }

    @Test
    fun `an explicitly empty selection explains how to recover`() {
        var shownAll = false
        composeRule.setContent {
            NoSourcesSelected(onShowAll = { shownAll = true })
        }

        composeRule.onNodeWithText("No sources selected").assertIsDisplayed()
        composeRule.onNodeWithText("Show all sources").performClick()

        assertTrue(shownAll)
    }

    @Test
    fun `a running archive page shows progress instead of the button`() {
        composeRule.setContent {
            HomeFooter(
                loadState = ended(),
                itemCount = 12,
                onRetry = {},
                onLoadOlder = {},
                archiveLoading = true
            )
        }

        composeRule.onNodeWithText("Loading older stories…").assertIsDisplayed()
    }

    private fun ended(): CombinedLoadStates {
        val idle = LoadState.NotLoading(endOfPaginationReached = true)
        return CombinedLoadStates(
            refresh = idle,
            prepend = LoadState.NotLoading(endOfPaginationReached = false),
            append = idle,
            source = LoadStates(
                refresh = idle,
                prepend = LoadState.NotLoading(endOfPaginationReached = false),
                append = idle
            )
        )
    }
}
