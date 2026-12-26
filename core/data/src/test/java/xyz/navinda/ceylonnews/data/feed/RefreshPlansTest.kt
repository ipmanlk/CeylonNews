package xyz.navinda.ceylonnews.data.feed

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/** The history walk rules the plan builds from a recipe. */
internal class RefreshPlansTest {
    @Test
    fun `a count named in the request address becomes the page size`() {
        val rules =
            checkNotNull(historyRules(recipeWith("https://ada.example/h?page={page}&limit=12")))

        assertEquals(12, rules.pageSize)
    }

    @Test
    fun `a count named in the request query becomes the page size`() {
        val base = recipeWith("https://ada.example/h?page={page}")
        val pages = base.history as xyz.navinda.ceylonnews.ingest.recipe.History.Pages
        val recipe = base.copy(
            history = pages.copy(
                fetch = pages.fetch.copy(query = mapOf("per_page" to JsonPrimitive(7)))
            )
        )
        val rules = checkNotNull(historyRules(recipe))

        assertEquals(7, rules.pageSize)
    }

    @Test
    fun `a broken count falls back to the largest answer the refresh saw`() {
        val rules = checkNotNull(
            historyRules(recipeWith("https://ada.example/h?page={page}&limit=0"), 9)
        )

        assertEquals(9, rules.pageSize)
    }

    @Test
    fun `a recipe that names no count falls back to the default page size`() {
        val rules = checkNotNull(historyRules(recipeWith("https://ada.example/h?page={page}")))

        assertEquals(30, rules.pageSize)
        assertNull(historyRules(ownRecipe()))
    }

    private fun recipeWith(url: String): Recipe {
        val pages = pagesHistory()
        return ownRecipe(history = pages.copy(fetch = pages.fetch.copy(url = url)))
    }
}
