package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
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
 * The embed contract on screen: a playable file shows the Media3 player, a
 * provider without a native player shows the provider player, unsupported
 * media explains itself, and players exist only near the viewport. The YouTube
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

    @Test
    fun `an embed without a player shows an unavailable card`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleVideoBlock(block = embed("https://example.test/article/1"))
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(UNAVAILABLE_TAG, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Open original", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a video below the viewport creates and releases its player with the viewport`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    Spacer(modifier = Modifier.height(1.dp).testTag(TOP_TAG))
                    Spacer(modifier = Modifier.height(2_400.dp))
                    Spacer(modifier = Modifier.height(1.dp).testTag(MARKER_TAG))
                    ArticleVideoBlock(block = embed("https://example.test/clip.mp4"))
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PLAYER_TAG, useUnmergedTree = true).assertDoesNotExist()

        composeRule.onNodeWithTag(MARKER_TAG, useUnmergedTree = true).performScrollTo()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(PLAYER_TAG, useUnmergedTree = true).assertExists()

        composeRule.onNodeWithTag(TOP_TAG, useUnmergedTree = true).performScrollTo()
        composeRule.waitForIdle()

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
        const val PROVIDER_TAG = "inline-provider"
        const val UNAVAILABLE_TAG = "video-unavailable"
        const val TOP_TAG = "video-top"
        const val MARKER_TAG = "video-marker"
    }
}
