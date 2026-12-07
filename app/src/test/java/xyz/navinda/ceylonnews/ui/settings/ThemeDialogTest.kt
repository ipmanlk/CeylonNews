package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.ui.common.ThemeDialog

/**
 * The theme dialog contract: all three choices render with their names, and
 * the active choice reports itself selected.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class ThemeDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `all three choices render with the active one selected`() {
        composeRule.setContent {
            ThemeDialog(current = ThemeChoice.System, onSelect = {}, onDismiss = {})
        }

        composeRule.onNodeWithText(SYSTEM, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(LIGHT, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(DARK, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(BLACK, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(SYSTEM, useUnmergedTree = true).assertIsSelected()
    }

    private companion object {
        const val SYSTEM = "System default"
        const val LIGHT = "Light"
        const val DARK = "Dark"
        const val BLACK = "AMOLED black"
    }
}
