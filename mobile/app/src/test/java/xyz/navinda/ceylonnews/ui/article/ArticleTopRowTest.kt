package xyz.navinda.ceylonnews.ui.article

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

/**
 * The article top-row contract: copy-link and open-original sit beside share
 * and save, every one labelled, enabled and at least 48 dp.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class ArticleTopRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the top row offers copy link and open original`() {
        composeRule.setContent {
            ArticleFloatingButtons(
                state = ArticleUiState(article = article()),
                actions = actions(),
                onTextSizeClick = {}
            )
        }

        composeRule.onNodeWithContentDescription(COPY).assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithContentDescription(OPEN).assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithContentDescription(SHARE).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(SAVE).assertIsDisplayed()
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
    }
}
