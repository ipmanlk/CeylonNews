package xyz.navinda.ceylonnews.ingest.engine.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.BlockOp
import xyz.navinda.ceylonnews.ingest.recipe.Clean
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern

class LooseTextTest {
    private val baseUrl = "https://news.example/story"

    @Test
    fun `loose text split by two breaks takes leading steps`() {
        val clean = Clean(
            leading = listOf(BlockOp(dropIf = RecipePattern("""^Advertisement$"""))),
            tidy = TestWords.noTidy()
        )
        val html = "Advertisement<br><br>First report line.<br><br>" +
            "Second line with <strong>bold</strong> and <a href=\"/guide\">a guide</a>."
        val result = BodyCleaner.clean(html, clean, TestWords.ENGLISH, baseUrl = baseUrl)
        assertEquals("First report line. Second line with bold and a guide.", result.text)
        assertFalse(result.text.contains("Advertisement"))
        assertTrue(result.html.contains("<p>First report line.</p>"))
        assertTrue(result.html.contains("<strong>bold</strong>"))
        assertTrue(result.html.contains("https://news.example/guide"))
    }

    @Test
    fun `loose text beside a paragraph is a block`() {
        val clean = Clean(
            trailing = listOf(BlockOp(dropWords = "tags")),
            tidy = TestWords.noTidy()
        )
        val html = "<div>Loose intro with <em>style</em>.<p>Second paragraph text.</p>" +
            "Tags: example, archive</div>"
        val result = BodyCleaner.clean(html, clean, TestWords.ENGLISH, baseUrl = baseUrl)
        assertEquals("Loose intro with style. Second paragraph text.", result.text)
        assertTrue(result.html.contains("<em>style</em>"))
    }

    @Test
    fun `a single break stays inside the paragraph`() {
        val clean = Clean(tidy = TestWords.noTidy())
        val html = "<div>First line<br>Second line<p>Third paragraph.</p></div>"
        val result = BodyCleaner.clean(html, clean, TestWords.ENGLISH, baseUrl = baseUrl)
        assertEquals("First line Second line Third paragraph.", result.text)
        assertTrue(result.html.contains("<br>"))
    }
}
