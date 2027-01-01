package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.health.SourceOutage
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.ui.common.SourcePill
import xyz.navinda.ceylonnews.ui.common.SourceSelectionDialog

/** The source dialog offers Recommended, All and an additive custom list. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SourceSelectionDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `outage note is shown in the same checkbox row`() {
        composeRule.setContent {
            SourceSelectionDialog(
                sources = sources,
                choice = SourceChoice.Recommended,
                recommendedIds = setOf("bbc"),
                outages = mapOf("bbc" to SourceOutage.NeverWorked),
                onSave = {},
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText("BBC").assertIsOn()
        composeRule.onNodeWithText("Stories from this source aren't available right now")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Ada").assertIsOff()
    }

    @Test
    fun `Recommended shows its ids checked and a tap adds to them`() {
        var saved: SourceChoice? = null
        composeRule.setContent {
            SourceSelectionDialog(
                sources = sources,
                choice = SourceChoice.Recommended,
                recommendedIds = setOf("bbc", "derana"),
                onSave = { saved = it },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(RECOMMENDED).assertIsSelected()
        composeRule.onNodeWithText(ALL).assertIsDisplayed()
        composeRule.onNodeWithText(CUSTOM_HEADING).assertIsDisplayed()
        composeRule.onNodeWithText("BBC").assertIsOn()
        composeRule.onNodeWithText("Derana").assertIsOn()
        composeRule.onNodeWithText("Ada").assertIsOff()
        composeRule.onNodeWithTag("sourceSelectionEmpty:Ada", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("sourceSelectionChecked:Ada", useUnmergedTree = true)
            .assertDoesNotExist()

        composeRule.onNodeWithText("Ada").performClick()
        composeRule.onNodeWithText("Ada").assertIsOn()
        composeRule.onNodeWithTag("sourceSelectionChecked:Ada", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("sourceSelectionEmpty:Ada", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText("BBC").assertIsOn()
        composeRule.onNodeWithText(RECOMMENDED).assertIsNotSelected()
        composeRule.onNodeWithText(DONE).performClick()

        composeRule.runOnIdle {
            assertEquals(SourceChoice.Only(setOf("bbc", "derana", "ada")), saved)
        }
    }

    @Test
    fun `All sources saves every source`() {
        var saved: SourceChoice? = null
        composeRule.setContent {
            SourceSelectionDialog(
                sources = sources,
                choice = SourceChoice.Recommended,
                recommendedIds = setOf("bbc"),
                onSave = { saved = it },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(ALL).performClick()
        composeRule.onNodeWithText("Ada").assertIsOn()
        composeRule.onNodeWithText("BBC").assertIsOn()
        composeRule.onNodeWithText("Derana").assertIsOn()
        composeRule.onNodeWithText(DONE).performClick()

        composeRule.runOnIdle { assertEquals(SourceChoice.All, saved) }
    }

    @Test
    fun `ticking every source resolves to All`() {
        var saved: SourceChoice? = null
        composeRule.setContent {
            SourceSelectionDialog(
                sources = sources,
                choice = SourceChoice.Only(setOf("bbc")),
                recommendedIds = setOf("bbc", "derana"),
                onSave = { saved = it },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText("Ada").performClick()
        composeRule.onNodeWithText("Derana").performClick()
        composeRule.onNodeWithText("Extra").performClick()
        composeRule.onNodeWithText(DONE).performClick()

        composeRule.runOnIdle { assertEquals(SourceChoice.All, saved) }
    }

    @Test
    fun `unticking to the recommended set resolves to Recommended`() {
        var saved: SourceChoice? = null
        composeRule.setContent {
            SourceSelectionDialog(
                sources = sources,
                choice = SourceChoice.Only(setOf("bbc", "derana", "ada")),
                recommendedIds = setOf("bbc", "derana"),
                onSave = { saved = it },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText("Ada").performClick()
        composeRule.onNodeWithText(RECOMMENDED).assertIsSelected()
        composeRule.onNodeWithText(DONE).performClick()

        composeRule.runOnIdle { assertEquals(SourceChoice.Recommended, saved) }
    }

    @Test
    fun `with nothing checked Done is disabled and a hint explains why`() {
        var saved: SourceChoice? = null
        composeRule.setContent {
            SourceSelectionDialog(
                sources = sources,
                choice = SourceChoice.Only(setOf("bbc")),
                recommendedIds = setOf("bbc", "derana"),
                onSave = { saved = it },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText("BBC").performClick()
        composeRule.onNodeWithText(HINT).assertIsDisplayed()
        composeRule.onNodeWithText(DONE).assertIsNotEnabled()
        composeRule.onNodeWithText(DONE).performClick()

        composeRule.runOnIdle { assertEquals(null, saved) }
    }

    @Test
    fun `a long list scrolls while Done stays reachable`() {
        val many = (1..40).map { SourcePill("s$it", "Source $it") }
        var saved: SourceChoice? = null
        composeRule.setContent {
            SourceSelectionDialog(
                sources = many,
                choice = SourceChoice.Recommended,
                recommendedIds = setOf("s1", "s2"),
                onSave = { saved = it },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(DONE).assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithText("Source 40").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Source 40").performClick()
        composeRule.onNodeWithText(DONE).performClick()

        composeRule.runOnIdle {
            assertEquals(SourceChoice.Only(setOf("s1", "s2", "s40")), saved)
        }
    }

    private val sources = listOf(
        SourcePill("ada", "Ada"),
        SourcePill("bbc", "BBC"),
        SourcePill("derana", "Derana"),
        SourcePill("extra", "Extra")
    )

    private companion object {
        const val RECOMMENDED = "Recommended"
        const val ALL = "All sources"
        const val CUSTOM_HEADING = "Or choose your own"
        const val HINT = "Choose at least one source"
        const val DONE = "Done"
    }
}
