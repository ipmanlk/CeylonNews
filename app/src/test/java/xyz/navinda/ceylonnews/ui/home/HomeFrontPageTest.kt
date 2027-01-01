package xyz.navinda.ceylonnews.ui.home

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.designsystem.CnTheme
import xyz.navinda.ceylonnews.ui.common.SourcePill
import xyz.navinda.ceylonnews.ui.common.feed.FeedFirstLoad
import xyz.navinda.ceylonnews.ui.common.feed.FeedSessionUi
import xyz.navinda.ceylonnews.ui.common.feed.FeedUiState
import xyz.navinda.ceylonnews.ui.common.feed.HomeTopStories
import xyz.navinda.ceylonnews.ui.common.feed.SourceTabsRow

/** The front page contract: source filtering and the opening four stories. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class HomeFrontPageTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `source tabs toggle one publisher and All clears the filter`() {
        var toggled: String? = null
        var cleared = false
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                SourceTabsRow(
                    sources = listOf(SourcePill("bbc", "BBC"), SourcePill("ai", "Al Jazeera")),
                    selectedIds = emptySet(),
                    onToggle = { toggled = it },
                    onClear = { cleared = true },
                    onMoreSources = {}
                )
            }
        }

        composeRule.onNodeWithText("Al Jazeera", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Al Jazeera", useUnmergedTree = true).performClick()
        assertEquals("ai", toggled)

        composeRule.onNodeWithText("All", useUnmergedTree = true).performClick()
        assertTrue(cleared)
    }

    @Test
    fun `More sources is an action after the source tabs`() {
        var more = false
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                SourceTabsRow(
                    sources = listOf(SourcePill("bbc", "BBC")),
                    selectedIds = emptySet(),
                    onToggle = {},
                    onClear = {},
                    onMoreSources = { more = true }
                )
            }
        }

        composeRule.onNodeWithText("More sources")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        assertTrue(more)
    }

    @Test
    fun `Home opens the source dialog from More sources and saves the choice`() {
        var saved: SourceChoice? = null
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                val items = flowOf(PagingData.empty<FeedItem>()).collectAsLazyPagingItems()
                HomeScreen(
                    state = HomeUiState(
                        language = Language.En,
                        sources = listOf(SourcePill("bbc", "BBC")),
                        allSources = listOf(
                            SourcePill("bbc", "BBC"),
                            SourcePill("derana", "Derana")
                        ),
                        sourceChoice = SourceChoice.Recommended
                    ),
                    items = items,
                    actions = HomeActions(
                        onToggleSource = {},
                        onClearSources = {},
                        onRefreshFeed = {},
                        onOpenArticle = {},
                        onSetHideRead = {},
                        onOpenMenu = {},
                        onOpenSource = { _, _ -> },
                        onSaveSourceChoice = { saved = it }
                    ),
                    session = FeedSessionUi(
                        state = FeedUiState(firstLoad = FeedFirstLoad.EMPTY),
                        onScroll = {},
                        onRetry = {},
                        onRefresh = {},
                        onKeepLooking = {},
                        onReleaseHeld = {}
                    )
                )
            }
        }

        composeRule.onNodeWithText("More sources").performScrollTo().performClick()
        composeRule.onNodeWithText("All sources").performClick()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.runOnIdle { assertEquals(SourceChoice.All, saved) }
    }

    @Test
    fun `the opening package shows a lead and three secondary headlines`() {
        val items = (1..4).map { item(it.toString()) }
        var opened: String? = null
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                HomeTopStories(
                    items = items,
                    now = NOW,
                    readLabel = "Read",
                    actionsLabel = "Actions",
                    sourceClickLabel = "Open source",
                    onOpenArticle = { opened = it },
                    onOpenMenu = {},
                    onOpenSource = { _, _ -> }
                )
            }
        }

        composeRule.onNodeWithText("Story 1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Story 2", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Story 3", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Story 4", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithText("Story 1", useUnmergedTree = true).performClick()
        assertEquals("1", opened)
    }

    private fun item(id: String) = FeedItem(
        article = ArticleEntity(
            id = id,
            sourceId = "source",
            sourceName = "Source",
            title = "Story $id",
            url = "https://example.test/$id",
            language = "en",
            ingestedAt = NOW,
            excerpt = null,
            imageUrl = null,
            imageWidth = null,
            imageHeight = null,
            fetchedAt = NOW
        ),
        isRead = false
    )

    private companion object {
        const val NOW = 1_700_000_000_000
    }
}
