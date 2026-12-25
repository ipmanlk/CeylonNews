package xyz.navinda.ceylonnews.ingest.engine.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.BlockOp
import xyz.navinda.ceylonnews.ingest.recipe.Clean
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Replacement

class BlockRulesTest {
    private val baseUrl = "https://news.example/story"

    @Test
    fun `anchors match the whole block text, not each node`() {
        val start = Clean(
            anywhere = listOf(BlockOp(cut = RecipePattern("""^Advert"""))),
            tidy = TestWords.noTidy()
        )
        val html = """<p>Read this <a href="/notice">Advert</a> notice.</p>"""
        val leading = BodyCleaner.clean(html, start, TestWords.ENGLISH, baseUrl = baseUrl)
        assertEquals("Read this Advert notice.", leading.text)
        assertTrue(leading.html.contains(">Advert</a>"))

        val end = Clean(
            anywhere = listOf(BlockOp(cut = RecipePattern("""word$"""))),
            tidy = TestWords.noTidy()
        )
        val ending = BodyCleaner.clean(
            """<p>Before <a href="/x">last word</a>after</p>""",
            end,
            TestWords.ENGLISH,
            baseUrl = baseUrl
        )
        assertEquals("Before last wordafter", ending.text)
        assertTrue(ending.html.contains(">last word</a>"))
    }

    @Test
    fun `a match crossing bold formatting is cut`() {
        val clean = Clean(
            leading = listOf(BlockOp(cut = RecipePattern("""Published\s+3\s+hours\s+ago\s*"""))),
            tidy = TestWords.noTidy()
        )
        val html = """<p>Published <strong>3 hours ago</strong> The warning stays in force.</p>"""
        val result = BodyCleaner.clean(html, clean, TestWords.ENGLISH, baseUrl = baseUrl)
        assertEquals("The warning stays in force.", result.text)
    }

    @Test
    fun `a replacement crossing formatting keeps the text around it`() {
        val clean = Clean(
            anywhere = listOf(
                BlockOp(
                    replace = listOf(
                        Replacement(
                            RecipePattern("""(\d+)\s+hours\s+ago"""),
                            "earlier today"
                        )
                    )
                )
            ),
            tidy = TestWords.noTidy()
        )
        val html = """<p>Updated <em>3 hours ago</em> and the warning stays in force.</p>"""
        val result = BodyCleaner.clean(html, clean, TestWords.ENGLISH, baseUrl = baseUrl)
        assertEquals("Updated earlier today and the warning stays in force.", result.text)
    }

    @Test
    fun `zero length matches change nothing`() {
        val clean = Clean(
            anywhere = listOf(
                BlockOp(replace = listOf(Replacement(RecipePattern("^"), "X")))
            ),
            tidy = TestWords.noTidy()
        )
        val html = """<p>Alpha <strong>beta</strong>.</p>"""
        val result = BodyCleaner.clean(html, clean, TestWords.ENGLISH, baseUrl = baseUrl)
        assertEquals("Alpha beta.", result.text)
        assertTrue(result.skips.isEmpty())
    }
}
