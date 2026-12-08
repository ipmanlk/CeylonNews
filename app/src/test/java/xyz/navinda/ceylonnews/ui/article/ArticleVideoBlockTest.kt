package xyz.navinda.ceylonnews.ui.article

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.VideoLoading
import xyz.navinda.ceylonnews.designsystem.CnTheme
import xyz.navinda.ceylonnews.ui.common.DataPolicy
import xyz.navinda.ceylonnews.ui.common.LocalDataPolicy

/**
 * The embed contract on screen: a playable file shows the Media3 player, and a
 * provider without a native player shows the provider player. The YouTube
 * branch mounts a platform player view and is covered by the URL routing tests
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
                ArticleVideoBlock(block = embed("https://example.test/clip.mp4"))
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PLAYER_TAG, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(PROVIDER, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `a provider without a native player shows the provider player`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleVideoBlock(block = embed("https://www.facebook.com/watch/?v=123"))
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PROVIDER_TAG, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag(PLAYER_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `tap to load shows a placeholder and creates the player only after a tap`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalDataPolicy provides DataPolicy(video = VideoLoading.TapToLoad)
                ) {
                    ArticleVideoBlock(block = embed("https://example.test/clip.mp4"))
                }
            }
        }

        composeRule.onNodeWithText("Tap to play video").assertIsDisplayed()
        composeRule.onNodeWithTag(PLAYER_TAG, useUnmergedTree = true).assertDoesNotExist()

        composeRule.onNodeWithText("Tap to play video").performClick()

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PLAYER_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun embed(url: String) = ContentBlock.Embed(
        provider = PROVIDER,
        url = url,
        title = null
    )

    private companion object {
        const val PROVIDER = "Facebook"
        const val PLAYER_TAG = "inline-player"
        const val PROVIDER_TAG = "inline-provider"
    }
}
