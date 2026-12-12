package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.CardRecipe
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.ui.common.feed.cardRecipe
import xyz.navinda.ceylonnews.ui.common.feed.distinctExcerpt

/**
 * The density contract: comfortable leads with a hero then standards, compact
 * renders every row compact.
 */
class FeedDensityTest {
    @Test
    fun `comfortable leads with hero then standards`() {
        assertEquals(CardRecipe.Hero, cardRecipe(FeedDensity.Comfortable, 0))
        assertEquals(CardRecipe.Standard, cardRecipe(FeedDensity.Comfortable, 1))
        assertEquals(CardRecipe.Standard, cardRecipe(FeedDensity.Comfortable, 3))
        assertEquals(CardRecipe.Compact, cardRecipe(FeedDensity.Comfortable, 4))
        assertEquals(CardRecipe.Compact, cardRecipe(FeedDensity.Comfortable, 40))
    }

    @Test
    fun `compact renders every row compact`() {
        assertEquals(CardRecipe.Compact, cardRecipe(FeedDensity.Compact, 0))
        assertEquals(CardRecipe.Compact, cardRecipe(FeedDensity.Compact, 1))
        assertEquals(CardRecipe.Compact, cardRecipe(FeedDensity.Compact, 40))
    }

    @Test
    fun `an excerpt that repeats the headline is dropped`() {
        assertEquals(
            null,
            distinctExcerpt(
                "Budget passes after a long debate",
                "Budget passes after a long debate."
            )
        )
        assertEquals(
            "Tax changes explained.",
            distinctExcerpt("Budget passes", "Tax changes explained.")
        )
    }
}
