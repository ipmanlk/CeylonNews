package xyz.navinda.ceylonnews.ui.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.designsystem.CnTheme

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
