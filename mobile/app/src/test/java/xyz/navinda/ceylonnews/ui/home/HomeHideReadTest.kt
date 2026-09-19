package xyz.navinda.ceylonnews.ui.home

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

/**
 * The feed with read stories hidden still renders its cards and never shows
 * the hidden-read explanation while rows remain. This stays separate from
 * [FeedReadStateTest] so each class keeps a single composition style.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class HomeHideReadTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a visible feed never shows the hidden-read explanation`() {
        val pager = flowOf(PagingData.from(listOf(item("1", read = true))))
        composeRule.setContent {
            val items = pager.collectAsLazyPagingItems()
            HomeScreen(
                state = HomeUiState(hideRead = true),
                items = items,
                actions = HomeActions(
                    onToggleSource = {},
                    onClearSources = {},
                    onRefreshSources = {},
                    onOpenArticle = {},
                    onSetHideRead = {},
                    onOpenMenu = {},
                    onOpenSource = { _, _ -> }
                )
            )
        }

        composeRule.waitForIdle()
        assertTrue(
            "the feed card should be composed",
            composeRule.onAllNodesWithText("Story 1", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        composeRule.onNodeWithText(SHOW_READ, useUnmergedTree = true).assertDoesNotExist()
    }

    private fun item(id: String, read: Boolean) = FeedItem(article = article(id), isRead = read)

    private fun article(id: String) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Story $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = NOW - 3_600_000,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = NOW - 3_600_000
    )

    private companion object {
        const val NOW = 1_700_000_000_000
        const val SHOW_READ = "Show read stories"
    }
}
