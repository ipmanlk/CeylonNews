package xyz.navinda.ceylonnews.ui.article

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The listen contract: every content language maps to its voice locale, the
 * controls name their action in each state, and stop only appears off idle.
 */
class ListenTest {
    @Test
    fun `content codes map to voice locales`() {
        assertEquals(Locale.ENGLISH, ttsLocale("en"))
        assertEquals(Locale.forLanguageTag("si"), ttsLocale("si"))
        assertEquals(Locale.forLanguageTag("ta"), ttsLocale("ta"))
    }

    @Test
    fun `unknown codes fall back to english`() {
        assertEquals(Locale.ENGLISH, ttsLocale("xx"))
        assertEquals(Locale.ENGLISH, ttsLocale(null))
    }

    @RunWith(AndroidJUnit4::class)
    @Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
    class Controls {
        @get:Rule
        val composeRule = createComposeRule()

        @Test
        fun `idle offers play only`() {
            composeRule.setContent {
                ListenControls(state = ListenState.Idle, onPlay = {}, onPause = {}, onStop = {})
            }

            composeRule.onNodeWithContentDescription(PLAY).assertIsDisplayed()
            composeRule.onNodeWithContentDescription(PAUSE).assertDoesNotExist()
            composeRule.onNodeWithContentDescription(STOP).assertDoesNotExist()
        }

        @Test
        fun `playing offers pause and stop`() {
            composeRule.setContent {
                ListenControls(state = ListenState.Playing, onPlay = {}, onPause = {}, onStop = {})
            }

            composeRule.onNodeWithContentDescription(PAUSE).assertIsDisplayed()
            composeRule.onNodeWithContentDescription(STOP).assertIsDisplayed()
            composeRule.onNodeWithContentDescription(PLAY).assertDoesNotExist()
        }

        @Test
        fun `paused offers resume and stop`() {
            composeRule.setContent {
                ListenControls(state = ListenState.Paused, onPlay = {}, onPause = {}, onStop = {})
            }

            composeRule.onNodeWithContentDescription(RESUME).assertIsDisplayed()
            composeRule.onNodeWithContentDescription(STOP).assertIsDisplayed()
            composeRule.onNodeWithContentDescription(PAUSE).assertDoesNotExist()
        }

        @Test
        fun `icon buttons perform play, pause, resume and stop in turn`() {
            val state = mutableStateOf(ListenState.Idle)
            composeRule.setContent {
                ListenControls(
                    state = state.value,
                    onPlay = { state.value = ListenState.Playing },
                    onPause = { state.value = ListenState.Paused },
                    onStop = { state.value = ListenState.Idle }
                )
            }

            for (action in listOf(PLAY, PAUSE, RESUME, STOP)) {
                composeRule.onNodeWithText(action).assertDoesNotExist()
                composeRule.onNodeWithContentDescription(action).performClick()
            }
            composeRule.onNodeWithContentDescription(PLAY).assertIsDisplayed()
            composeRule.onNodeWithContentDescription(STOP).assertDoesNotExist()
        }

        private companion object {
            const val PLAY = "Listen"
            const val RESUME = "Resume"
            const val PAUSE = "Pause"
            const val STOP = "Stop"
        }
    }
}
