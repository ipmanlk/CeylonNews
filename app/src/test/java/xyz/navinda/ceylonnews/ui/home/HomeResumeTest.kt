package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.designsystem.CnTheme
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
 * The resume contract on screen: the card names the section, the article and
 * how far the reader got.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class HomeResumeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the resume card names its article and progress`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ResumeRow(
                    entry = ResumeEntry(article = article(), scroll = 0.4f),
                    now = NOW,
                    onOpen = {}
                )
            }
        }

        composeRule.onNodeWithText(TITLE, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(SECTION, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(PERCENT, substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("continueReadingSection", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun `the resume section leaves space before the feed`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                Column {
                    ResumeRow(
                        entry = ResumeEntry(article = article(), scroll = 0.4f),
                        now = NOW,
                        onOpen = {}
                    )
                    Box(modifier = Modifier.size(1.dp).testTag("feed-start"))
                }
            }
        }

        val progress = composeRule.onNodeWithTag("readingProgress", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val feedStart = composeRule.onNodeWithTag("feed-start", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue(
            "the feed must not touch the continue-reading progress bar",
            feedStart.top - progress.bottom >= 24f
        )
    }

    private fun article() = ArticleEntity(
        id = "1",
        sourceId = "source",
        sourceName = "Source",
        title = TITLE,
        url = "https://example.test/1",
        language = "en",
        ingestedAt = NOW,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = NOW
    )

    private companion object {
        const val NOW = 1_700_000_000_000
        const val TITLE = "Fuel prices revised"
        const val SECTION = "CONTINUE READING"
        const val PERCENT = "40% read"
    }
}
