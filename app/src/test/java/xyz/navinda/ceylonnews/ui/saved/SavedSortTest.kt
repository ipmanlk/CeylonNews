package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort

/**
 * The saved-at contract on screen: every card names when it was saved, and the
 * sort control names the active order.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SavedSortTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `cards name their saved moment and the sort names its order`() {
        composeRule.setContent {
            Column {
                SavedCard(
                    saved = row(),
                    now = NOW,
                    onOpen = {},
                    onUnsave = {}
                )
                SortRow(sort = SavedSort.OldestSaved, onClick = {})
            }
        }

        composeRule.onNodeWithText(SAVED_AGO, substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(OLDEST, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the sort dialog marks the active order as selected`() {
        composeRule.setContent {
            SortDialog(
                current = SavedSort.NewestPublished,
                onSelect = {},
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(PUBLISHED).assertIsSelected()
    }

    private fun row() = SavedEntity(
        articleId = "1",
        savedAt = NOW - 3_600_000,
        title = "Fuel prices revised",
        sourceName = "Source",
        imageUrl = null,
        ingestedAt = NOW - 7_200_000
    )

    private companion object {
        const val NOW = 1_700_000_000_000
        const val SAVED_AGO = "Saved 1 hr ago"
        const val OLDEST = "Oldest saved"
        const val PUBLISHED = "Newest published"
    }
}
