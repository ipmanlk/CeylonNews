package xyz.navinda.ceylonnews.ui.common

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.repository.MenuArticle

/**
 * The long-press menu contract: an unread, unsaved article offers saving,
 * sharing and marking read, while a read, saved one offers the reverse.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class CardMenuTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `an unread unsaved article offers save share and mark read`() {
        composeRule.setContent {
            CardMenu(
                article = article(read = false),
                saved = false,
                onDismiss = {},
                onToggleSave = {},
                onShare = {},
                onToggleRead = {}
            )
        }

        composeRule.onNodeWithText(SAVE, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(SHARE, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(MARK_READ, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(UNSAVE, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText(MARK_UNREAD, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `a read saved article offers unsave and mark unread`() {
        composeRule.setContent {
            CardMenu(
                article = article(read = true),
                saved = true,
                onDismiss = {},
                onToggleSave = {},
                onShare = {},
                onToggleRead = {}
            )
        }

        composeRule.onNodeWithText(UNSAVE, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(MARK_UNREAD, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(SAVE, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `an article without a link hides sharing`() {
        composeRule.setContent {
            CardMenu(
                article = article(read = false).copy(url = null),
                saved = false,
                onDismiss = {},
                onToggleSave = {},
                onShare = null,
                onToggleRead = {}
            )
        }

        composeRule.onNodeWithText(SHARE, useUnmergedTree = true).assertDoesNotExist()
    }

    private fun article(read: Boolean) = MenuArticle(
        id = "1",
        title = "Coastal protection plan approved",
        url = "https://example.test/1",
        sourceName = "Daily News",
        isRead = read
    )

    private companion object {
        const val SAVE = "Save"
        const val UNSAVE = "Unsave"
        const val SHARE = "Share"
        const val MARK_READ = "Mark as read"
        const val MARK_UNREAD = "Mark as unread"
    }
}
