package xyz.navinda.ceylonnews.ui.home

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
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

/** The featured pager remains capped on wide windows while using the extra width. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w1000dp-h800dp-xhdpi")
class FeaturedCarouselResponsiveTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `wide content keeps a bounded responsive pager`() {
        composeRule.setContent {
            CnContentColumn {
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
        }

        val bounds = composeRule.onNodeWithTag("featuredPager", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val rootBounds = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("wide feed content should be capped", bounds.width < rootBounds.width)
        assertTrue(
            "wide pager should use its available width",
            bounds.width >= rootBounds.width * 0.5f
        )
        assertTrue(
            "wide pager should preserve a hero aspect ratio",
            bounds.height > bounds.width * 0.55f
        )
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
