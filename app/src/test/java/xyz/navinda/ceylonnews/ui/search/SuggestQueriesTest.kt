package xyz.navinda.ceylonnews.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The suggestion contract: prefix matches outrank substring matches, recent
 * searches outrank sources outrank saved outrank history, repeats collapse
 * case-insensitively, and the list is capped.
 */
class SuggestQueriesTest {
    @Test
    fun `prefix beats substring and recent beats the rest`() {
        val suggestions = suggestQueries(
            input = "cric",
            recent = listOf("weather today"),
            sources = listOf("Cricket HQ"),
            saved = listOf("my cricket diary"),
            history = listOf("cricket finals", "cricket fever")
        )

        assertEquals(
            listOf(
                QuerySuggestion("Cricket HQ", SuggestionKind.Source),
                QuerySuggestion("cricket finals", SuggestionKind.History),
                QuerySuggestion("cricket fever", SuggestionKind.History),
                QuerySuggestion("my cricket diary", SuggestionKind.Saved)
            ),
            suggestions
        )
    }

    @Test
    fun `recent matches come first in their stored order`() {
        val suggestions = suggestQueries(
            input = "ne",
            recent = listOf("netball scores", "news at nine"),
            sources = listOf("Newswire"),
            saved = emptyList(),
            history = emptyList()
        )

        assertEquals(
            listOf(
                QuerySuggestion("netball scores", SuggestionKind.Recent),
                QuerySuggestion("news at nine", SuggestionKind.Recent),
                QuerySuggestion("Newswire", SuggestionKind.Source)
            ),
            suggestions
        )
    }

    @Test
    fun `repeats collapse onto the highest rank`() {
        val suggestions = suggestQueries(
            input = "cricket",
            recent = listOf("Cricket"),
            sources = listOf("cricket"),
            saved = listOf("CRICKET"),
            history = listOf("cricket")
        )

        assertEquals(listOf(QuerySuggestion("Cricket", SuggestionKind.Recent)), suggestions)
    }

    @Test
    fun `the list is capped`() {
        val suggestions = suggestQueries(
            input = "a",
            recent = emptyList(),
            sources = emptyList(),
            saved = emptyList(),
            history = List(10) { "story $it about a win" },
            limit = 5
        )

        assertEquals(5, suggestions.size)
    }

    @Test
    fun `blank input suggests nothing`() {
        assertEquals(
            emptyList<QuerySuggestion>(),
            suggestQueries("   ", listOf("cricket"), emptyList(), emptyList(), emptyList())
        )
    }

    @Test
    fun `matching ignores case`() {
        val suggestions = suggestQueries(
            input = "WEATHER",
            recent = listOf("weather today"),
            sources = emptyList(),
            saved = emptyList(),
            history = emptyList()
        )

        assertEquals(
            listOf(QuerySuggestion("weather today", SuggestionKind.Recent)),
            suggestions
        )
    }
}
