package xyz.navinda.ceylonnews.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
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

/** The featured group pages through lead stories and exposes its state to TalkBack. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class FeaturedCarouselTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `indicator selects another featured story`() {
        composeRule.setContent {
            FeaturedCarousel(
                items = listOf(item("1"), item("2"), item("3")),
                now = NOW,
                onOpenArticle = {},
                onOpenMenu = {},
                onOpenSource = { _, _ -> },
                readLabel = "Read",
                actionsLabel = "Show actions",
                sourceClickLabel = "Show source feed"
            )
        }

        composeRule.onNodeWithTag("featuredPageIndicator-0", useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        composeRule.onNodeWithTag("featuredPageIndicator-2", useUnmergedTree = true)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("featuredPageIndicator-0", useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
        composeRule.onNodeWithTag("featuredPageIndicator-2", useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        composeRule.onNodeWithText("Story 3", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("1 / 3", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `pager announces the current featured page`() {
        composeRule.setContent {
            FeaturedCarousel(
                items = listOf(item("1"), item("2")),
                now = NOW,
                onOpenArticle = {},
                onOpenMenu = {},
                onOpenSource = { _, _ -> },
                readLabel = "Read",
                actionsLabel = "Show actions",
                sourceClickLabel = "Show source feed"
            )
        }

        val description = composeRule.onNodeWithTag("featuredPager", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
        assertTrue(description.joinToString().contains("Featured story 1 of 2"))
    }

    @Test
    fun `carousel advances after its dwell interval`() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            FeaturedCarousel(
                items = listOf(item("1"), item("2")),
                now = NOW,
                onOpenArticle = {},
                onOpenMenu = {},
                onOpenSource = { _, _ -> },
                readLabel = "Read",
                actionsLabel = "Show actions",
                sourceClickLabel = "Show source feed"
            )
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(FEATURED_AUTO_ADVANCE_MILLIS + 1)
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("featuredPageIndicator-1", useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    @Test
    fun `shrinking the stories while the pager sits on a later page stays safe`() {
        var stories by mutableStateOf(listOf(item("1"), item("2"), item("3")))
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            FeaturedCarousel(
                items = stories,
                now = NOW,
                onOpenArticle = {},
                onOpenMenu = {},
                onOpenSource = { _, _ -> },
                readLabel = "Read",
                actionsLabel = "Show actions",
                sourceClickLabel = "Show source feed"
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("featuredPageIndicator-2", useUnmergedTree = true)
            .performClick()
        // The scroll animation is now in flight with the frame clock frozen,
        // matching a user who changes the source filter mid-swipe.
        stories = listOf(item("9"))
        composeRule.mainClock.advanceTimeBy(FEATURED_AUTO_ADVANCE_MILLIS + 1_000)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Story 9", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun item(id: String) = FeedItem(
        article = ArticleEntity(
            id = id,
            sourceId = "source",
            sourceName = "Source",
            title = "Story $id",
            url = "https://example.test/$id",
            language = "en",
            ingestedAt = NOW - 3_600_000,
            excerpt = "A short summary for story $id.",
            imageUrl = null,
            imageWidth = null,
            imageHeight = null,
            fetchedAt = NOW - 3_600_000
        ),
        isRead = false
    )

    private companion object {
        const val NOW = 1_700_000_000_000
    }
}
