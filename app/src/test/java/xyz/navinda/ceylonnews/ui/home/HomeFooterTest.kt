package xyz.navinda.ceylonnews.ui.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.paging.CombinedLoadStates
import androidx.paging.LoadState
import androidx.paging.LoadStates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.ui.common.feed.HomeFooter

/** The footer while the next page loads or fails. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeFooterTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a failed append offers a retry that runs`() {
        var retries = 0
        composeRule.setContent {
            HomeFooter(
                loadState = appending(LoadState.Error(IllegalStateException("offline"))),
                onRetry = { retries++ }
            )
        }

        composeRule.onNodeWithText("Retry").assertIsDisplayed().performClick()

        assertEquals(1, retries)
    }

    @Test
    fun `an append in progress shows the loading row`() {
        composeRule.setContent {
            HomeFooter(loadState = appending(LoadState.Loading), onRetry = {})
        }

        composeRule.onNodeWithText("Loading more…").assertIsDisplayed()
    }

    @Test
    fun `a settled append shows no footer row`() {
        composeRule.setContent {
            HomeFooter(loadState = appending(LoadState.NotLoading(false)), onRetry = {})
        }

        assertTrue(composeRule.onAllNodesWithText("Retry").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Loading more…").fetchSemanticsNodes().isEmpty())
    }

    private fun appending(append: LoadState): CombinedLoadStates {
        val idle = LoadState.NotLoading(endOfPaginationReached = false)
        return CombinedLoadStates(
            refresh = idle,
            prepend = idle,
            append = append,
            source = LoadStates(refresh = idle, prepend = idle, append = append)
        )
    }
}
