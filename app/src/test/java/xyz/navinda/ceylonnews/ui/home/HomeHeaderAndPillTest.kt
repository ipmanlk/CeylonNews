package xyz.navinda.ceylonnews.ui.home

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.designsystem.CnTheme
import xyz.navinda.ceylonnews.ui.common.feed.NewStoriesPill

/**
 * The pill caps large counts and the header line reports loading and quiet refreshing.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class HomeHeaderAndPillTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the pill shows the count up to ninety nine and caps above it`() {
        val count = mutableStateOf(5)
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                NewStoriesPill(count = count.value, onClick = {})
            }
        }
        composeRule.onNodeWithTag("newStories.label", useUnmergedTree = true)
            .assertTextEquals("5 new stories")

        composeRule.runOnIdle { count.value = 99 }
        composeRule.onNodeWithTag("newStories.label", useUnmergedTree = true)
            .assertTextEquals("99 new stories")

        composeRule.runOnIdle { count.value = 100 }
        composeRule.onNodeWithTag("newStories.label", useUnmergedTree = true)
            .assertTextEquals("99+ new stories")
    }

    @Test
    fun `the header line shows loading and checking states or the date`() {
        val checking = mutableStateOf(false)
        val loading = mutableStateOf(true)
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                HomeHeader(
                    scrolled = false,
                    date = "Monday, 1 June",
                    checking = checking.value,
                    loading = loading.value,
                    onHeight = {}
                )
            }
        }
        composeRule.onNodeWithTag("home.headerLine", useUnmergedTree = true)
            .assertTextEquals("Getting the latest news…")

        composeRule.runOnIdle {
            loading.value = false
            checking.value = true
        }
        composeRule.onNodeWithTag("home.headerLine", useUnmergedTree = true)
            .assertTextEquals("Checking for new stories…")

        composeRule.runOnIdle { checking.value = false }
        composeRule.onNodeWithTag("home.headerLine", useUnmergedTree = true)
            .assertTextEquals("Monday, 1 June")
    }
}
