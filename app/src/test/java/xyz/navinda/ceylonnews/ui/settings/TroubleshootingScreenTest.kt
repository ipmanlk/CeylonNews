package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.health.SourceHealthState
import xyz.navinda.ceylonnews.designsystem.CnTheme

/** Troubleshooting shows the helper actions, bundle details and health, problems first. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class TroubleshootingScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the actions come first and fire`() {
        var checked = false
        var reset = false
        var shared = false
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                TroubleshootingScreen(
                    state = TroubleshootingUiState(
                        bundleVersion = 7,
                        packagedVersion = 5,
                        downloadedVersion = 7,
                        updatesConfigured = true
                    ),
                    actions = TroubleshootingActions(
                        onCheckNow = { checked = true },
                        onResetSourceList = { reset = true },
                        onShareDiagnostics = { shared = true }
                    )
                )
            }
        }

        composeRule.onNodeWithText("Check for source updates").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Restore built-in source list").performClick()
        composeRule.onNodeWithText("Share a troubleshooting report").performClick()
        composeRule.runOnIdle {
            assertTrue(checked)
            assertTrue(reset)
            assertTrue(shared)
        }
    }

    @Test
    fun `check for updates is hidden when updates are not configured`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                TroubleshootingScreen(
                    state = TroubleshootingUiState(updatesConfigured = false),
                    actions = TroubleshootingActions()
                )
            }
        }

        composeRule.onNodeWithText("Restore built-in source list").assertIsDisplayed()
        composeRule.onNodeWithText("Check for source updates").assertDoesNotExist()
    }

    @Test
    fun `bundle versions and timestamps are shown`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                TroubleshootingScreen(
                    state = TroubleshootingUiState(
                        bundleVersion = 7,
                        packagedVersion = 5,
                        downloadedVersion = 7,
                        lastCheckedAt = NOW,
                        lastUpdatedAt = NOW
                    ),
                    actions = TroubleshootingActions()
                )
            }
        }

        composeRule.onNodeWithTag("troubleshooting.list")
            .performScrollToNode(hasText("SOURCE BUNDLE"))
        composeRule.onNodeWithText("SOURCE BUNDLE").assertIsDisplayed()
        composeRule.onNodeWithText("Bundle version").assertIsDisplayed()
        composeRule.onAllNodesWithText("7").assertCountEquals(2)
        composeRule.onNodeWithText("Version in the app").assertIsDisplayed()
        composeRule.onNodeWithText("5").assertIsDisplayed()
        composeRule.onNodeWithText("Last checked").assertIsDisplayed()
        composeRule.onNodeWithText("Last error").assertIsDisplayed()
    }

    @Test
    fun `problem sources appear before healthy ones`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                TroubleshootingScreen(
                    state = TroubleshootingUiState(
                        health = listOf(
                            SourceHealthRow("Ada", "en", SourceHealthState.HEALTHY, null),
                            SourceHealthRow("Beta", "en", SourceHealthState.FAILING, null),
                            SourceHealthRow("Gamma", "en", SourceHealthState.PAUSED, null)
                        )
                    ),
                    actions = TroubleshootingActions()
                )
            }
        }

        val beta = composeRule.onNodeWithText("Beta · English").fetchSemanticsNode()
        val gamma = composeRule.onNodeWithText("Gamma · English").fetchSemanticsNode()
        val ada = composeRule.onNodeWithText("Ada · English").fetchSemanticsNode()
        assertTrue(
            "problems come first: beta=${beta.boundsInRoot} ada=${ada.boundsInRoot}",
            beta.boundsInRoot.top < ada.boundsInRoot.top
        )
        assertTrue(gamma.boundsInRoot.top < ada.boundsInRoot.top)
    }

    @Test
    fun `back returns to Settings`() {
        var back = false
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                TroubleshootingScreen(
                    state = TroubleshootingUiState(),
                    actions = TroubleshootingActions(),
                    onBack = { back = true }
                )
            }
        }

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.runOnIdle { assertTrue(back) }
    }

    @Test
    fun `problems sort before healthy rows`() {
        val sorted = problemSourcesFirst(
            listOf(
                SourceHealthRow("Ada", "en", SourceHealthState.HEALTHY, null),
                SourceHealthRow("Beta", "en", SourceHealthState.STALE, null)
            )
        )
        assertEquals(listOf("Beta", "Ada"), sorted.map { it.sourceName })
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
