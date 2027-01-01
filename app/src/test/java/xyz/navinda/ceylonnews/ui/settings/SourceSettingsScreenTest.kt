package xyz.navinda.ceylonnews.ui.settings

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
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.designsystem.CnTheme
import xyz.navinda.ceylonnews.ui.common.SourcePill

/** The Settings source row names the active strategy and opens the same dialog. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SourceSettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the row names Recommended and opens the dialog`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                SourceSettingsScreen(
                    state = SourceSettingsUiState(
                        language = "en",
                        availableSources = listOf(SourcePill("derana", "Derana")),
                        sourceChoice = SourceChoice.Recommended
                    ),
                    actions = SourceSettingsActions()
                )
            }
        }

        composeRule.onNodeWithText("Recommended").assertIsDisplayed()
        composeRule.onNodeWithText("Choose sources").performClick()
        composeRule.onNodeWithText("Popular sources in your language").assertIsDisplayed()
    }

    @Test
    fun `the row names All sources and a custom count`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                SourceSettingsScreen(
                    state = SourceSettingsUiState(
                        language = "en",
                        availableSources = listOf(SourcePill("derana", "Derana")),
                        sourceChoice = SourceChoice.All
                    ),
                    actions = SourceSettingsActions()
                )
            }
        }

        composeRule.onNodeWithText("All sources").assertIsDisplayed()
    }

    @Test
    fun `a custom choice shows the number selected and saves the dialog choice`() {
        var saved: SourceChoice? = null
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                SourceSettingsScreen(
                    state = SourceSettingsUiState(
                        language = "en",
                        availableSources = listOf(
                            SourcePill("ada", "Ada"),
                            SourcePill("derana", "Derana")
                        ),
                        sourceChoice = SourceChoice.Only(setOf("ada", "derana"))
                    ),
                    actions = SourceSettingsActions(onSourcesChange = { saved = it })
                )
            }
        }

        composeRule.onNodeWithText("2 sources selected").assertIsDisplayed()
        composeRule.onNodeWithText("Choose sources").performClick()
        composeRule.onNodeWithText("Recommended").performClick()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.runOnIdle { assertEquals(SourceChoice.Recommended, saved) }
    }
}
