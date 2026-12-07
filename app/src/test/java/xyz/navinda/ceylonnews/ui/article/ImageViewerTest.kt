package xyz.navinda.ceylonnews.ui.article

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.ui.common.FeedbackController
import xyz.navinda.ceylonnews.ui.common.LocalFeedback

/**
 * The viewer contract: the caption reads, every image announces its place in
 * the set, and the close control is labelled.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class ImageViewerTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the viewer reads its caption, place and close`() {
        composeRule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalFeedback provides FeedbackController()
            ) {
                ImageViewerDialog(
                    images = listOf(
                        ViewerImage(url = null, description = "Flooded street"),
                        ViewerImage(url = null, description = null)
                    ),
                    startIndex = 0,
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("Flooded street", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(PLACE, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(CLOSE, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the viewer offers a labelled save control`() {
        composeRule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalFeedback provides FeedbackController()
            ) {
                ImageViewerDialog(
                    images = listOf(ViewerImage(url = null, description = null)),
                    startIndex = 0,
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription(SAVE, useUnmergedTree = true).assertIsDisplayed()
    }

    private companion object {
        const val PLACE = "Image 1 of 2"
        const val CLOSE = "Close viewer"
        const val SAVE = "Save image"
    }
}
