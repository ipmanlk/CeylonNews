package xyz.navinda.ceylonnews.ingest.engine.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.RecipeDefaults
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Replacement
import xyz.navinda.ceylonnews.ingest.recipe.TextOp

class TextOpsTest {
    @Test
    fun `default card title drops view and comment counters`() {
        assertEquals(
            "Govt denies claims",
            TextOps.apply(RecipeDefaults.CARD_TITLE, "Govt denies claims - 1,234 views").text
        )
        assertEquals(
            "Govt denies claims",
            TextOps.apply(RecipeDefaults.CARD_TITLE, "Govt denies claims (123 views)").text
        )
        assertEquals(
            "Govt denies claims",
            TextOps.apply(RecipeDefaults.CARD_TITLE, "Govt denies claims | 45 hits").text
        )
        assertEquals(
            "The Views of the Valley",
            TextOps.apply(RecipeDefaults.CARD_TITLE, "The Views of the Valley").text
        )
        assertEquals(
            "Top 10 Views",
            TextOps.apply(RecipeDefaults.CARD_TITLE, "Top 10 Views").text
        )
    }

    @Test
    fun `a recipe cut_end strips an invented publisher suffix`() {
        val ops = listOf(
            TextOp(cutEnd = RecipePattern("""\s*\|\s*Example Times""")),
            TextOp(
                cutEnd = RecipePattern("""\s*(?:PHOTOS\s*&\s*VIDEO\s+)?(?:I|-)\s*Example Times""")
            )
        )
        assertEquals("Headline", TextOps.apply(ops, "Headline | Example Times").text)
        assertEquals("Headline", TextOps.apply(ops, "Headline PHOTOS & VIDEO I Example Times").text)
    }

    @Test
    fun `cut_start cut_end cut_from and replace follow the format`() {
        val start = listOf(TextOp(cutStart = RecipePattern("""Colombo\s*[-–]\s*""")))
        assertEquals("Flood warning", TextOps.apply(start, "Colombo - Flood warning").text)

        val from = listOf(TextOp(cutFrom = RecipePattern("""\s*[-|]\s*Example Times$""")))
        assertEquals("Headline", TextOps.apply(from, "Headline - Example Times").text)

        val replace = listOf(
            TextOp(
                replace = listOf(
                    Replacement(RecipePattern("""(\d+)\s+views"""), "read by $1 readers")
                )
            )
        )
        assertEquals(
            "Storm report read by 12 readers",
            TextOps.apply(replace, "Storm report 12 views").text
        )

        val cut = listOf(TextOp(cut = RecipePattern("""\s*\[(?:photos|video)]""")))
        assertEquals("Headline now", TextOps.apply(cut, "Headline [photos] now").text)
    }

    @Test
    fun `html becomes plain text before the steps run`() {
        assertEquals("Storm <warning>", TextOps.plainText("<p>Storm <b>&lt;warning&gt;</b></p>"))
        assertEquals(
            "Storm warning",
            TextOps.apply(emptyList(), "<p>Storm <strong>warning</strong></p>").text
        )
    }

    @Test
    fun `a step that would empty a title is skipped and reported`() {
        val result = TextOps.apply(
            listOf(TextOp(cutFrom = RecipePattern(""".+"""))),
            "Storm warning"
        )
        assertEquals("Storm warning", result.text)
        assertEquals(1, result.skips.size)
        assertEquals(SkipReason.EMPTY_TEXT, result.skips.first().reason)
        assertEquals("cut_from", result.skips.first().step)
    }

    @Test
    fun `Sinhala and Tamil titles use the same steps`() {
        val sinhala = listOf(TextOp(cutEnd = RecipePattern("""\s*\|\s*අපගේ පුවත්""")))
        assertEquals(
            "ප්‍රධාන ප්‍රවෘත්තිය",
            TextOps.apply(sinhala, "ප්‍රධාන ප්‍රවෘත්තිය | අපගේ පුවත්").text
        )
        val tamil = listOf(TextOp(cutFrom = RecipePattern("""\s*[-–]\s*எங்கள் செய்தி""")))
        assertEquals(
            "முக்கிய செய்தி",
            TextOps.apply(tamil, "முக்கிய செய்தி - எங்கள் செய்தி").text
        )
    }

    @Test
    fun `cut_end anchors at the end and ignores an empty match`() {
        val ops = listOf(TextOp(cutEnd = RecipePattern("""(?:\s*\|\s*Example Times)?$""")))
        assertEquals("Headline", TextOps.apply(ops, "Headline | Example Times").text)
        val flagged = listOf(TextOp(cutEnd = RecipePattern("""(?i)(?:\s*\|\s*EXAMPLE TIMES)?$""")))
        assertEquals("Headline", TextOps.apply(flagged, "Headline | Example Times").text)
        assertEquals(
            "Headline - Other Paper",
            TextOps.apply(flagged, "Headline - Other Paper").text
        )
        assertEquals(
            "Headline",
            TextOps.apply(listOf(TextOp(cutEnd = RecipePattern("""$"""))), "Headline").text
        )
    }

    @Test
    fun `a broken pattern leaves the value unchanged`() {
        val result = TextOps.apply(listOf(TextOp(cut = RecipePattern("("))), "Storm warning")
        assertEquals("Storm warning", result.text)
        assertTrue(result.skips.isEmpty())
    }
}
