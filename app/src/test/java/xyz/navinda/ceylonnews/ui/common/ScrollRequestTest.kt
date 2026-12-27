package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A request to go to the top is answered once, however often the screen comes back. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ScrollRequestTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var tick by mutableIntStateOf(0)
    private var onScreen by mutableStateOf(true)
    private var answers = 0

    @Test
    fun `returning to a screen does not repeat an old request`() {
        composeRule.setContent {
            val screens = rememberSaveableStateHolder()
            if (onScreen) {
                screens.SaveableStateProvider("home") {
                    OnScrollRequest(tick) { answers += 1 }
                }
            }
        }
        composeRule.runOnIdle { assertEquals(0, answers) }

        tick = 1
        composeRule.runOnIdle { assertEquals(1, answers) }

        onScreen = false
        composeRule.waitForIdle()
        onScreen = true
        composeRule.runOnIdle { assertEquals(1, answers) }

        tick = 2
        composeRule.runOnIdle { assertEquals(2, answers) }
    }
}
