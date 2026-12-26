package xyz.navinda.ceylonnews.ui.history

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleEntity

/**
 * The history per-item remove contract: every card carries a labelled, enabled
 * remove control beside its content.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class HistoryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `every card offers a labelled remove control`() {
        val pager = flowOf(PagingData.from(listOf(row())))
        composeRule.setContent {
            val items = pager.collectAsLazyPagingItems()
            HistoryScreen(
                items = items,
                actions = HistoryActions(
                    onOpenArticle = {},
                    onRemoveEntry = {},
                    onClearHistory = {},
                    onBrowseArticles = {}
                )
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription(REMOVE, useUnmergedTree = true)
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    @Test
    fun `long press marks a read story unread`() {
        var marked: String? = null
        val pager = flowOf(PagingData.from(listOf(row())))
        composeRule.setContent {
            val items = pager.collectAsLazyPagingItems()
            HistoryScreen(
                items = items,
                actions = HistoryActions(
                    onOpenArticle = {},
                    onRemoveEntry = {},
                    onClearHistory = {},
                    onBrowseArticles = {},
                    onMarkUnread = { marked = it }
                )
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Fuel prices revised")
            .performSemanticsAction(SemanticsActions.OnLongClick)
        composeRule.runOnIdle { assertEquals("1", marked) }
    }

    @Test
    fun `the undo bar explains a cleared history and calls undo`() {
        var undone = false
        val pager = flowOf(PagingData.from(listOf(row())))
        composeRule.setContent {
            val items = pager.collectAsLazyPagingItems()
            HistoryScreen(
                items = items,
                actions = HistoryActions(
                    onOpenArticle = {},
                    onRemoveEntry = {},
                    onClearHistory = {},
                    onBrowseArticles = {}
                ),
                pendingUndo = HistoryUndoKind.Cleared,
                onUndo = { undone = true }
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("History cleared").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.runOnIdle { assertTrue(undone) }
    }

    private fun row() = ArticleEntity(
        id = "1",
        sourceId = "source",
        sourceName = "Source",
        title = "Fuel prices revised",
        url = "https://example.test/1",
        language = "en",
        ingestedAt = 1_700_000_000_000,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = 1_700_000_000_000
    )

    private companion object {
        const val REMOVE = "Remove from history"
    }
}
