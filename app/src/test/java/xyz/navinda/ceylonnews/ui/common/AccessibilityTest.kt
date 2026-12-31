package xyz.navinda.ceylonnews.ui.common

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.designsystem.CnTheme
import xyz.navinda.ceylonnews.designsystem.components.CnSearchBox
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle

/**
 * The accessibility contracts: section titles expose themselves as headings,
 * and the search field carries a real label rather than placeholder-only.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class AccessibilityTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a section title is a heading`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                CnSectionTitle(text = "Display")
            }
        }

        composeRule.onNodeWithText("DISPLAY", useUnmergedTree = true).assertIsDisplayed()
        val node = composeRule.onNodeWithText("DISPLAY", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertTrue(
            "the section title should carry heading semantics",
            node.config.contains(SemanticsProperties.Heading)
        )
    }

    @Test
    fun `the search field carries its label`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                CnSearchBox(
                    value = "",
                    onValueChange = {},
                    placeholder = "Search articles…",
                    label = "Search articles"
                )
            }
        }

        composeRule.onNodeWithContentDescription("Search articles", useUnmergedTree = true)
            .assertIsDisplayed()
    }
}
