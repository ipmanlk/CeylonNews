package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort

/**
 * The saved-at contract on screen: every card names when it was saved, and
 * the sort control names the active order.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SavedSortTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `cards name their saved moment and the sort names its order`() {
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
                sort = SavedSort.OldestSaved,
                onSortChange = {}
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText(SAVED_AGO, substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(OLDEST, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun row(): SavedEntity {
        val now = System.currentTimeMillis()
        return SavedEntity(
            articleId = "1",
            savedAt = now - 3_600_000,
            title = "Fuel prices revised",
            sourceName = "Source",
            imageUrl = null,
            ingestedAt = now - 7_200_000
        )
    }

    private companion object {
        const val SAVED_AGO = "Saved 1 hr ago"
        const val OLDEST = "Oldest saved"
    }
}
