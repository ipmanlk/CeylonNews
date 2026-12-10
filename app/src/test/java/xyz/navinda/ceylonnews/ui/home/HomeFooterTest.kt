package xyz.navinda.ceylonnews.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import xyz.navinda.ceylonnews.ui.common.feed.NoSourcesSelected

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

    @Test
    fun `reaching the end loads older stories once`() {
        var calls = 0
        composeRule.setContent {
            HomeFooter(
                loadState = ended(),
                itemCount = 12,
                onRetry = {},
                onLoadOlder = { calls++ },
                autoLoadOlder = true
            )
        }

        composeRule.waitForIdle()

        assertEquals(1, calls)
    }

    @Test
    fun `an auto load does not repeat while the footer stays visible`() {
        var calls = 0
        var count by mutableIntStateOf(12)
        composeRule.setContent {
            HomeFooter(
                loadState = ended(),
                itemCount = count,
                onRetry = {},
                onLoadOlder = { calls++ },
                autoLoadOlder = true
            )
        }
        composeRule.waitForIdle()
        assertEquals(1, calls)

        count = 18
        composeRule.waitForIdle()

        assertEquals(1, calls)
    }

    @Test
    fun `auto load rearms when paging has more local stories to consume`() {
        var calls = 0
        var reachedEnd by mutableStateOf(true)
        composeRule.setContent {
            HomeFooter(
                loadState = ended(reachedEnd),
                itemCount = 12,
                onRetry = {},
                onLoadOlder = { calls++ },
                autoLoadOlder = true
            )
        }
        composeRule.waitForIdle()
        assertEquals(1, calls)

        composeRule.runOnIdle { reachedEnd = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { reachedEnd = true }
        composeRule.waitForIdle()

        assertEquals(2, calls)
    }

    private fun ended(reachedEnd: Boolean = true): CombinedLoadStates {
        val idle = LoadState.NotLoading(endOfPaginationReached = true)
        val append = LoadState.NotLoading(endOfPaginationReached = reachedEnd)
        return CombinedLoadStates(
            refresh = idle,
            prepend = LoadState.NotLoading(endOfPaginationReached = false),
            append = append,
            source = LoadStates(
                refresh = idle,
                prepend = LoadState.NotLoading(endOfPaginationReached = false),
                append = append
            )
        )
    }
}
