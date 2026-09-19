package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.FolderEntity

/**
 * The folders contract on screen: the row names everything with a way to make
 * more, the selection bar counts with its bulk actions, and both dialogs name
 * their purpose.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SavedFoldersTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the folder row names everything and offers more`() {
        composeRule.setContent {
            FolderRow(
                folders = listOf(
                    FolderEntity("tech", "Tech", 1_000),
                    FolderEntity("trip", "Trip", 2_000)
                ),
                activeFolderId = "tech",
                onSelect = {},
                onNewFolder = {},
                onDeleteFolder = {}
            )
        }

        composeRule.onNodeWithText(ALL, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Tech", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Trip", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(NEW_FOLDER, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the selection bar counts with its bulk actions`() {
        composeRule.setContent {
            SelectionBar(
                count = 2,
                onClose = {},
                onSelectAll = {},
                onMove = {},
                onRemove = {}
            )
        }

        composeRule.onNodeWithText(COUNT, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(SELECT_ALL, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(MOVE, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(REMOVE, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the move dialog lists folders with a way out`() {
        composeRule.setContent {
            MoveDialog(
                folders = listOf(FolderEntity("tech", "Tech", 1_000)),
                onMove = {},
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(MOVE_TO, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Tech", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(NO_FOLDER, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the new folder dialog names its field`() {
        composeRule.setContent {
            NewFolderDialog(onCreate = {}, onDismiss = {})
        }

        composeRule.onNodeWithText(NEW_FOLDER, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(CREATE, useUnmergedTree = true).assertIsDisplayed()
    }

    private companion object {
        const val ALL = "All"
        const val NEW_FOLDER = "New folder"
        const val COUNT = "2 selected"
        const val SELECT_ALL = "Select all"
        const val MOVE = "Move"
        const val REMOVE = "Remove"
        const val MOVE_TO = "Move to"
        const val NO_FOLDER = "No folder"
        const val CREATE = "Create"
    }
}
