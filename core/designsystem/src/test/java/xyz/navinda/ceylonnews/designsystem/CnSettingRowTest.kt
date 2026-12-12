package xyz.navinda.ceylonnews.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.designsystem.components.CnChoiceRow
import xyz.navinda.ceylonnews.designsystem.components.CnSettingRow

/**
 * The settings row contract: a long value moves under its label instead of
 * squeezing it, the whole row stays a 48 dp target, and a choice exposes its
 * selected state as a radio button.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w320dp-h640dp-xxhdpi")
class CnSettingRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a long value moves below the label`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                CnSettingRow(
                    label = LABEL,
                    value = LONG_VALUE,
                    onClick = {}
                )
            }
        }

        val label = composeRule.onNodeWithText(LABEL, useUnmergedTree = true)
            .fetchSemanticsNode()
        val value = composeRule.onNodeWithText(LONG_VALUE, useUnmergedTree = true)
            .fetchSemanticsNode()
        composeRule.onNodeWithText(LABEL, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(LONG_VALUE, useUnmergedTree = true).assertIsDisplayed()
        assertTrue("the label keeps a visible width", label.size.width > 0)
        assertTrue(
            "the value sits on its own line: label=${label.boundsInRoot} value=${value.boundsInRoot}",
            value.boundsInRoot.top >= label.boundsInRoot.bottom
        )
    }

    @Test
    fun `the whole row keeps a 48 dp touch target`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                CnSettingRow(
                    label = LABEL,
                    value = SHORT_VALUE,
                    onClick = {}
                )
            }
        }

        val row = composeRule.onNode(hasText(LABEL) and hasClickAction())
            .fetchSemanticsNode()
        val minimum = with(composeRule.density) { 48.dp.roundToPx() }
        assertTrue("row height was ${row.size.height}", row.size.height >= minimum)
    }

    @Test
    fun `the active choice is a selected radio button`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                Column {
                    CnChoiceRow(label = "Dark", selected = true, onClick = {})
                    CnChoiceRow(label = "Light", selected = false, onClick = {})
                }
            }
        }

        val dark = composeRule.onNode(hasText("Dark") and hasClickAction()).fetchSemanticsNode()
        val light = composeRule.onNode(hasText("Light") and hasClickAction()).fetchSemanticsNode()
        assertEquals(Role.RadioButton, dark.config.getOrNull(SemanticsProperties.Role))
        assertEquals(true, dark.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(false, light.config.getOrNull(SemanticsProperties.Selected))
    }

    private companion object {
        const val LABEL = "Content language"
        const val SHORT_VALUE = "English"
        const val LONG_VALUE =
            "Sinhala, Tamil and English with a translated value that cannot fit on one line"
    }
}
