package xyz.navinda.ceylonnews.ui.article

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleEntity

/**
 * The article top-row contract: the reading controls stay compact, and the
 * secondary link actions live in the overflow sheet.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class ArticleTopRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `secondary link actions live in the overflow sheet`() {
        composeRule.setContent {
            ArticleFloatingButtons(
                state = ArticleUiState(article = article()),
                actions = actions(),
                onTextSizeClick = {}
            )
        }

        composeRule.onNodeWithContentDescription(SHARE).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(SAVE).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(COPY).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(OPEN).assertDoesNotExist()

        composeRule.onNodeWithContentDescription(MORE).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(COPY).assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithText(OPEN).assertIsDisplayed().assertIsEnabled()
    }

    private fun article() = ArticleEntity(
        id = "1",
        sourceId = "source",
        sourceName = "Source",
        title = "Story",
        url = "https://example.test/1",
        language = "en",
        ingestedAt = 1_700_000_000_000,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = 1_700_000_000_000
    )

    private fun actions() = ArticleActions(
        onBack = {},
        onRetry = {},
        onToggleSaved = {},
        onShare = {},
        onOpenArticle = {},
        onReadOriginal = {},
        onFontSizeChange = {},
        onCopyLink = {}
    )

    private companion object {
        const val COPY = "Copy link"
        const val OPEN = "Open original"
        const val SHARE = "Share article"
        const val SAVE = "Save article"
        const val MORE = "Show actions"
    }
}
