package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.designsystem.CnTheme
import xyz.navinda.ceylonnews.ui.common.FeedbackController
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.SourcePill

/** Settings has one plain News sources row, and nothing about bundles or health. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SettingsSourceRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the News sources row names Recommended and opens the dialog`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalFeedback provides FeedbackController()
                ) {
                    SettingsScreen(
                        state = SettingsUiState(
                            language = "en",
                            availableSources = listOf(SourcePill("derana", "Derana")),
                            recommendedIds = setOf("derana"),
                            sourceChoice = SourceChoice.Recommended
                        ),
                        actions = settingsActions()
                    )
                }
            }
        }

        composeRule.onNodeWithText("News sources").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Recommended").assertIsDisplayed()
        composeRule.onNodeWithText("News sources").performClick()
        composeRule.onNodeWithText("Popular sources in your language").assertIsDisplayed()
    }

    @Test
    fun `the News sources row names All sources and a custom count`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalFeedback provides FeedbackController()
                ) {
                    SettingsScreen(
                        state = SettingsUiState(
                            language = "en",
                            availableSources = listOf(
                                SourcePill("ada", "Ada"),
                                SourcePill("derana", "Derana")
                            ),
                            sourceChoice = SourceChoice.All
                        ),
                        actions = settingsActions()
                    )
                }
            }
        }

        composeRule.onNodeWithText("News sources").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("All sources").assertIsDisplayed()
    }

    @Test
    fun `a custom choice shows the number selected and saves the dialog choice`() {
        var saved: SourceChoice? = null
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalFeedback provides FeedbackController()
                ) {
                    SettingsScreen(
                        state = SettingsUiState(
                            language = "en",
                            availableSources = listOf(
                                SourcePill("ada", "Ada"),
                                SourcePill("derana", "Derana")
                            ),
                            recommendedIds = setOf("derana"),
                            sourceChoice = SourceChoice.Only(setOf("ada", "derana"))
                        ),
                        actions = settingsActions(onSourceChoiceChange = { saved = it })
                    )
                }
            }
        }

        composeRule.onNodeWithText("2 sources selected").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("News sources").performClick()
        composeRule.onNodeWithText("Recommended").performClick()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.runOnIdle { assertEquals(SourceChoice.Recommended, saved) }
    }

    @Test
    fun `no bundle version or source health appears in Settings`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalFeedback provides FeedbackController()
                ) {
                    SettingsScreen(state = SettingsUiState(), actions = settingsActions())
                }
            }
        }

        for (text in listOf(
            "Source bundle",
            "Bundle version",
            "Source health",
            "Last checked",
            "Diagnostics"
        )) {
            assertEquals(
                "$text should not be on Settings",
                0,
                composeRule.onAllNodesWithText(text, substring = true, ignoreCase = true)
                    .fetchSemanticsNodes().size
            )
        }
        composeRule.onNodeWithText("News sources").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the About card opens troubleshooting`() {
        var opened = false
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalFeedback provides FeedbackController()
                ) {
                    SettingsScreen(
                        state = SettingsUiState(),
                        actions = settingsActions(onOpenTroubleshooting = { opened = true })
                    )
                }
            }
        }

        composeRule.onNodeWithText("Troubleshooting").performScrollTo().performClick()
        composeRule.runOnIdle { assertTrue(opened) }
    }

    private fun settingsActions(
        onOpenTroubleshooting: () -> Unit = {},
        onSourceChoiceChange: (SourceChoice) -> Unit = {}
    ) = SettingsActions(
        onThemeChange = {},
        onLanguageChange = {},
        onCustomFontChange = {},
        onFontSizeChange = {},
        onDensityChange = {},
        onHideReadChange = {},
        onClearCache = {},
        onRefreshIntervalChange = {},
        onMobileDataChange = {},
        onReset = {},
        onOpenSaved = {},
        onOpenHistory = {},
        onOpenLicenses = {},
        onOpenTroubleshooting = onOpenTroubleshooting,
        onSourceChoiceChange = onSourceChoiceChange
    )
}
