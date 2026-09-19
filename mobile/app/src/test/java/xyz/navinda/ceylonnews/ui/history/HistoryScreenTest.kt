package xyz.navinda.ceylonnews.ui.history

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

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
