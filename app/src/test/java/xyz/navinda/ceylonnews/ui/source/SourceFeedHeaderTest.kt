package xyz.navinda.ceylonnews.ui.source

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.designsystem.CnTheme

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceFeedHeaderTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the note sits under the source name on the same edge`() {
        composeRule.setContent {
            CnTheme {
                SourceFeedHeader(
                    sourceName = "EconomyNext",
                    note = "No new stories since Tuesday",
                    scrolled = false,
                    onBack = {},
                    onHeight = {}
                )
            }
        }

        composeRule.onNodeWithText("No new stories since Tuesday").assertIsDisplayed()
        val name = composeRule.onNodeWithText("EconomyNext").getUnclippedBoundsInRoot()
        val note = composeRule.onNodeWithText("No new stories since Tuesday")
            .getUnclippedBoundsInRoot()
        assertEquals(name.left, note.left)
        assertTrue(note.top >= name.bottom)
    }
}
