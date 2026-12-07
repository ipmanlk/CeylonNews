package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.ui.common.HomeFilters
import xyz.navinda.ceylonnews.ui.common.SourcePill
import xyz.navinda.ceylonnews.ui.common.feed.CnPullToRefresh
import xyz.navinda.ceylonnews.ui.common.feed.FEATURED_AUTO_ADVANCE_MILLIS
import xyz.navinda.ceylonnews.ui.common.feed.FeaturedCarousel
import xyz.navinda.ceylonnews.ui.common.feed.FeedCard
import xyz.navinda.ceylonnews.ui.common.feed.FeedEmptyState
import xyz.navinda.ceylonnews.ui.common.feed.FeedRow
import xyz.navinda.ceylonnews.ui.common.feed.FeedSections
import xyz.navinda.ceylonnews.ui.common.feed.HomeError
import xyz.navinda.ceylonnews.ui.common.feed.HomeFooter
import xyz.navinda.ceylonnews.ui.common.feed.HomeSkeleton
import xyz.navinda.ceylonnews.ui.common.feed.NoSourcesSelected
import xyz.navinda.ceylonnews.ui.common.feed.SourcePillsRow
import xyz.navinda.ceylonnews.ui.common.feed.cardRecipe
import xyz.navinda.ceylonnews.ui.common.feed.homeFeedRows
import xyz.navinda.ceylonnews.ui.common.feed.sourceFeedRows
import xyz.navinda.ceylonnews.ui.common.feed.splitFeedItems

/**
 * The read-state contract of the feed: a read card carries the circled-check
 * indicator described by the localized read label, an unread card carries
 * none, and hiding read stories replaces an emptied feed with an explanation
 * that offers to show them again.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class FeedReadStateTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a read hero card marks itself and an unread one does not`() {
        composeRule.setContent {
            Column {
                FeedCard(index = 0, item = item("1", read = true), now = NOW, onClick = {})
                FeedCard(index = 0, item = item("2", read = false), now = NOW, onClick = {})
            }
        }

        composeRule.onNodeWithContentDescription(READ, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a read standard card marks itself`() {
        composeRule.setContent {
            FeedCard(index = 1, item = item("1", read = true), now = NOW, onClick = {})
        }

        composeRule.onNodeWithContentDescription(READ, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `an unread standard card shows no marker`() {
        composeRule.setContent {
            FeedCard(index = 1, item = item("1", read = false), now = NOW, onClick = {})
        }

        composeRule.onNodeWithContentDescription(READ, useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun `a read compact card marks itself`() {
        composeRule.setContent {
            FeedCard(index = 5, item = item("1", read = true), now = NOW, onClick = {})
        }

        composeRule.onNodeWithContentDescription(READ, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `an emptied feed explains hiding and offers to show read stories`() {
        composeRule.setContent {
            AllRead(onShowRead = {})
        }

        composeRule.onNodeWithText(ALL_READ_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(ALL_READ_BODY).assertIsDisplayed()
        composeRule.onNodeWithText(SHOW_READ).assertIsDisplayed()
    }

    @Test
    fun `a standard card source exposes its action`() {
        composeRule.setContent {
            FeedCard(
                index = 1,
                item = item("1", read = false),
                now = NOW,
                onClick = {},
                onOpenSource = { _, _ -> }
            )
        }

        val node = composeRule.onNodeWithTag("standardCardByline", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertTrue(
            "the source line should open its feed",
            node.config.contains(SemanticsActions.OnClick)
        )
    }

    @Test
    fun `a hero card shows its read time`() {
        val excerpt = EXCERPT
        composeRule.setContent {
            FeedCard(
                index = 0,
                item = item("1", read = false).copy(
                    article = article("1").copy(excerpt = excerpt)
                ),
                now = NOW,
                onClick = {}
            )
        }

        composeRule.onNodeWithText("1 min read", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun `standard cards show read time for unread and read stories`() {
        val excerpt = EXCERPT
        composeRule.setContent {
            androidx.compose.foundation.layout.Column {
                FeedCard(
                    index = 1,
                    item = item("1", read = false).copy(
                        article = article("1").copy(excerpt = excerpt)
                    ),
                    now = NOW,
                    onClick = {}
                )
                FeedCard(
                    index = 1,
                    item = item("2", read = true).copy(
                        article = article("2").copy(excerpt = excerpt)
                    ),
                    now = NOW,
                    onClick = {}
                )
            }
        }

        assertEquals(
            2,
            composeRule.onAllNodesWithText("min read", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().size
        )
    }

    @Test
    fun `a card without text shows no read time`() {
        composeRule.setContent {
            FeedCard(
                index = 1,
                item = item("1", read = false),
                now = NOW,
                onClick = {}
            )
        }

        composeRule.onNodeWithText("min read", substring = true, useUnmergedTree = true)
            .assertDoesNotExist()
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
        const val READ = "Read"
        const val SHOW_READ = "Show read stories"
        const val ALL_READ_TITLE = "No unread stories"
        const val ALL_READ_BODY = "Everything here is already read. " +
            "Turn Hide read off to browse the full feed."
        const val EXCERPT =
            "Heavy rain is expected across the western province as the monsoon strengthens."
    }
}
