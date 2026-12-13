package xyz.navinda.ceylonnews.ui.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class FeedAllReadTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `all read state explains hidden stories and can show them again`() {
        var showRead = false
        composeRule.setContent {
            AllRead(onShowRead = { showRead = true })
        }

        composeRule.onNodeWithText(ALL_READ_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(ALL_READ_BODY).assertIsDisplayed()
        composeRule.onNodeWithText(SHOW_READ).assertIsDisplayed().performClick()

        assertTrue(showRead)
    }

    private companion object {
        const val SHOW_READ = "Show read stories"
        const val ALL_READ_TITLE = "No unread stories"
        const val ALL_READ_BODY = "Everything here is already read. " +
            "Turn Hide read off to browse the full feed."
    }
}
