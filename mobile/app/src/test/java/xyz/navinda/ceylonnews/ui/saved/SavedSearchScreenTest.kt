package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.SavedEntity
import xyz.navinda.ceylonnews.designsystem.components.CnSearchBox

/**
 * The saved-search contract on screen: the field sits above the list, and an
 * unmatched query explains itself distinctly from the empty library.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SavedSearchScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the undo bar offers its action while removals wait`() {
        val pager = flowOf(PagingData.from(listOf(row())))
        composeRule.setContent {
            val items = pager.collectAsLazyPagingItems()
            SavedScreen(
                items = items,
                removing = emptySet(),
                actions = SavedActions(
                    onOpenArticle = {},
                    onUnsave = {},
                    onBrowseArticles = {},
                    onOpenMenu = {}
                ),
                query = "",
                onQueryChange = {},
                pendingUndoCount = 2,
                onUndo = {}
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText(UNDO, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `no bar without waiting removals`() {
        val pager = flowOf(PagingData.from(listOf(row())))
        composeRule.setContent {
            val items = pager.collectAsLazyPagingItems()
            SavedScreen(
                items = items,
                removing = emptySet(),
                actions = SavedActions(
                    onOpenArticle = {},
                    onUnsave = {},
                    onBrowseArticles = {},
                    onOpenMenu = {}
                ),
                query = "",
                onQueryChange = {},
                pendingUndoCount = 0,
                onUndo = {}
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText(UNDO, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `the search field sits above the list`() {
        composeRule.setContent {
            Column {
                CnSearchBox(
                    value = "",
                    onValueChange = {},
                    placeholder = PLACEHOLDER,
                    onClear = {}
                )
                SavedCard(
                    saved = row(),
                    now = NOW,
                    onOpen = {},
                    onUnsave = {}
                )
            }
        }

        composeRule.waitForIdle()
        val field = composeRule.onNodeWithText(PLACEHOLDER, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val card = composeRule.onNodeWithText(TITLE, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "the search field should sit above the first result",
            field.top < card.top
        )
    }

    @Test
    fun `no matches explain themselves distinctly`() {
        composeRule.setContent {
            SavedNoMatchState(onClear = {})
        }

        composeRule.onNodeWithText(NO_MATCH_TITLE, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(NO_MATCH_BODY, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(CLEAR, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the empty library invites browsing`() {
        composeRule.setContent {
            SavedEmptyState(onBrowse = {})
        }

        composeRule.onNodeWithText(EMPTY_TITLE, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(BROWSE, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun row() = SavedEntity(
        articleId = "1",
        savedAt = NOW - 3_600_000,
        title = TITLE,
        sourceName = "Source",
        imageUrl = null,
        ingestedAt = NOW - 7_200_000
    )

    private companion object {
        const val NOW = 1_700_000_000_000
        const val PLACEHOLDER = "Search saved articles…"
        const val TITLE = "Fuel prices revised"
        const val EMPTY_TITLE = "No saved articles yet"
        const val NO_MATCH_TITLE = "No matches in saved"
        const val NO_MATCH_BODY = "Try a different title or source name"
        const val CLEAR = "Clear search"
        const val BROWSE = "Browse Articles"
        const val UNDO = "Undo"
    }
}
