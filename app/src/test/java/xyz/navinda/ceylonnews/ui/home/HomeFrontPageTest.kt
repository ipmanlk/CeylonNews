package xyz.navinda.ceylonnews.ui.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.designsystem.CnTheme
import xyz.navinda.ceylonnews.ui.common.SourcePill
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
                    onClear = { cleared = true }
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
