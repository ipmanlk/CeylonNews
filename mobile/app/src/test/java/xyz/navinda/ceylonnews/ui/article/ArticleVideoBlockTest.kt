package xyz.navinda.ceylonnews.ui.article

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.designsystem.CnTheme

/**
 * The embed contract on screen: a playable file shows the inline player and a
 * provider without a native player shows the link tile. The YouTube branch
 * mounts a platform player view and is covered by the URL routing tests
 * instead.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class ArticleVideoBlockTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a playable file shows the inline player`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleVideoBlock(
                    block = embed("https://example.test/clip.mp4"),
                    onOpenExternal = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PLAYER_TAG, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(PROVIDER, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `a provider without a native player shows the tile`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleVideoBlock(
                    block = embed("https://www.facebook.com/watch/?v=123"),
                    onOpenExternal = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText(PROVIDER, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag(PLAYER_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    private fun embed(url: String) = ContentBlock.Embed(
        provider = PROVIDER,
        url = url,
        title = null
    )

    private companion object {
        const val PROVIDER = "Facebook"
        const val PLAYER_TAG = "inline-player"
    }
}
