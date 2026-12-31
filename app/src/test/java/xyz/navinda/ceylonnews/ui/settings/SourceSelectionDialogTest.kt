package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.ui.common.SourcePill

/** The source dialog keeps the feed's All-or-selected contract. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SourceSelectionDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `choosing a publisher saves only that selection`() {
        var saved: Set<String>? = null
        composeRule.setContent {
            SourceSelectionDialog(
                sources = sources,
                selected = null,
                onSave = { saved = it },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(BBC).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(BBC).assertIsSelected()
        composeRule.onNodeWithText(DONE).performClick()

        composeRule.runOnIdle { assertEquals(setOf("bbc"), saved) }
    }

    @Test
    fun `the all sources choice saves an unfiltered feed`() {
        var saved: Set<String>? = setOf("bbc")
        composeRule.setContent {
            SourceSelectionDialog(
                sources = sources,
                selected = setOf("bbc"),
                onSave = { saved = it },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(ALL).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(DONE).performClick()

        composeRule.runOnIdle { assertNull(saved) }
    }

    private val sources = listOf(
        SourcePill("bbc", "BBC"),
        SourcePill("derana", "Derana")
    )

    private companion object {
        const val BBC = "BBC"
        const val ALL = "All sources"
        const val DONE = "Done"
    }
}
