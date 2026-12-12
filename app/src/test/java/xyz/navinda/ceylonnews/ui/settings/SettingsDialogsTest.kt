package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleFontSize

/**
 * The settings choice contract: every option is offered and only the active
 * one reads as selected, so the state does not rely on colour alone.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SettingsDialogsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the text size dialog marks its active choice`() {
        composeRule.setContent {
            FontSizeDialog(
                current = ArticleFontSize.Large,
                onSelect = {},
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(LARGE).assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithText(MEDIUM).assertIsNotSelected()
    }

    private companion object {
        const val MEDIUM = "Medium"
        const val LARGE = "Large"
    }
}
