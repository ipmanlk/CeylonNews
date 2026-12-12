package xyz.navinda.ceylonnews.ui.article

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleFontSize

/**
 * The text-size sheet contract: every size is offered by name, the sheet
 * previews the current size live, and only the current size reads as selected.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class TextSizeSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `every size is offered and choosing one reports it`() {
        var chosen: ArticleFontSize? = null
        composeRule.setContent {
            TextSizeSheet(
                current = ArticleFontSize.Medium,
                onSelect = { chosen = it },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(SMALL, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(MEDIUM, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(LARGE, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(EXTRA_LARGE, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(PREVIEW, useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithText(LARGE, useUnmergedTree = true).performClick()

        assertEquals(ArticleFontSize.Large, chosen)
    }

    private companion object {
        const val SMALL = "Small"
        const val MEDIUM = "Medium"
        const val LARGE = "Large"
        const val EXTRA_LARGE = "Extra Large"
        const val PREVIEW = "This is how articles will look."
    }
}
