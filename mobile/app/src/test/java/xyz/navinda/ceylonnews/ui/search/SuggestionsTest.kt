package xyz.navinda.ceylonnews.ui.search

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The suggestions contract: each row runs its own query when chosen.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SuggestionsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `choosing a suggestion uses its text`() {
        var used: String? = null
        composeRule.setContent {
            Suggestions(
                suggestions = listOf(
                    QuerySuggestion("cricket finals", SuggestionKind.History),
                    QuerySuggestion("Cricket HQ", SuggestionKind.Source)
                ),
                onUseSuggestion = { used = it }
            )
        }

        composeRule.onNodeWithText("Cricket HQ", useUnmergedTree = true).performClick()

        assertEquals("Cricket HQ", used)
    }
}
