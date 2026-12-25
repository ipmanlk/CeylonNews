package xyz.navinda.ceylonnews.ingest.engine.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.BlockOp
import xyz.navinda.ceylonnews.ingest.recipe.Clean
import xyz.navinda.ceylonnews.ingest.recipe.RecipeDefaults
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern

class BodyCleanerTest {
    private val baseUrl = "https://news.example/story"

    @Test
    fun `default rules leave an innocent sentence alone`() {
        val result = BodyCleaner.clean(
            "<p>Fake accounts spread Sri Lanka news</p>",
            RecipeDefaults.CLEAN,
            TestWords.ENGLISH
        )
        assertEquals("Fake accounts spread Sri Lanka news", result.text)
        assertFalse(result.failed)
        assertTrue(result.skips.isEmpty())
    }

    @Test
    fun `remove drops elements named by a selector`() {
        val html = """
            <div class="advert-box">Buy now</div>
            <p>Useful reporting with enough detail for readers.</p>
        """.trimIndent()
        val result = BodyCleaner.clean(
            html,
            TestWords.plain(remove = listOf(".advert-box")),
            TestWords.ENGLISH
        )
        assertFalse(result.text.contains("Buy now"))
        assertTrue(result.text.contains("Useful reporting"))
    }

    @Test
    fun `remove_words matches whole parts of a class but never a longer word`() {
        val html = """
            <div class="print-button">Print this story</div>
            <div class="printButton">Print from a camel name</div>
            <div class="print_button">Print from an underscore name</div>
            <div class="blueprint">Blueprint archive</div>
            <p>Useful reporting with enough detail for readers.</p>
        """.trimIndent()
        val result = BodyCleaner.clean(
            html,
            TestWords.plain(removeWords = listOf("print")),
            TestWords.ENGLISH
        )
        assertFalse(result.text.contains("Print this story"))
        assertFalse(result.text.contains("Print from a camel name"))
        assertFalse(result.text.contains("Print from an underscore name"))
        assertTrue(result.text.contains("Blueprint archive"))
        assertTrue(result.text.contains("Useful reporting"))
    }

    @Test
    fun `a remove_words match over forty percent is skipped and reported`() {
        val html = """
            <div class="share-buttons">Share this report with every friend and every group you
              know so that the whole town reads it before the evening news.</div>
            <p>A short report.</p>
        """.trimIndent()
        val result = BodyCleaner.clean(
            html,
            TestWords.plain(removeWords = listOf("share")),
            TestWords.ENGLISH
        )
        assertTrue(result.text.contains("Share this report"))
        assertEquals(1, result.skips.size)
        val skip = result.skips.first()
        assertEquals("remove_words", skip.step)
        assertEquals("share", skip.rule)
        assertEquals(SkipReason.OVER_40_PERCENT, skip.reason)
        assertTrue((skip.share ?: 0.0) > 0.4)
        assertFalse(result.failed)
    }

    @Test
    fun `a small remove_words match is dropped without a report`() {
        val html = """
            <div class="share-buttons">Share</div>
            <p>Useful reporting with enough detail for readers to follow the story.</p>
        """.trimIndent()
        val result = BodyCleaner.clean(
            html,
            TestWords.plain(removeWords = listOf("share")),
            TestWords.ENGLISH
        )
        assertFalse(result.text.startsWith("Share"))
        assertTrue(result.skips.isEmpty())
    }

    @Test
    fun `cleaning away over eighty percent is a failure`() {
        val html = """
            <div class="whole">
              <p>Most of the article text lives inside this wrapper with enough words to be
                the clear majority of what the reader would have seen.</p>
            </div>
            <p>Tail.</p>
        """.trimIndent()
        val result = BodyCleaner.clean(
            html,
            TestWords.plain(remove = listOf(".whole")),
            TestWords.ENGLISH
        )
        assertEquals("Tail.", result.text)
        assertTrue(result.textBefore > result.textAfter)
        assertTrue(result.failed)
    }

    @Test
    fun `leading drop_if removes chrome and stops at the article`() {
        val clean = Clean(
            leading = listOf(BlockOp(dropIf = RecipePattern("""(?i)^advertisement$"""))),
            tidy = TestWords.noTidy()
        )
        val html = "<p>Advertisement</p><p>Useful reporting with enough detail.</p>"
        val result = BodyCleaner.clean(html, clean, TestWords.ENGLISH)
        assertEquals("Useful reporting with enough detail.", result.text)
    }

    @Test
    fun `leading cut keeps links and images around the matching text`() {
        val clean = Clean(
            leading = listOf(BlockOp(cut = RecipePattern("""Published\s+3\s+hours\s+ago\s*"""))),
            tidy = TestWords.noTidy()
        )
        val html = """
            <p>Published 3 hours ago The warning stays with <a href="/advice">our advice</a>
              <img src="/map.png"> for readers.</p>
        """.trimIndent()
        val result = BodyCleaner.clean(html, clean, TestWords.ENGLISH, baseUrl = baseUrl)
        assertEquals("The warning stays with our advice for readers.", result.text)
        assertTrue(result.html.contains("https://news.example/advice"))
        assertTrue(result.html.contains("https://news.example/map.png"))
    }

    @Test
    fun `trailing drop_words uses the language phrase list`() {
        val clean = Clean(
            trailing = listOf(BlockOp(dropWords = "tags")),
            tidy = TestWords.noTidy()
        )
        val html = "<p>Useful reporting with enough detail.</p><p>Tags: example, archive</p>"
        val result = BodyCleaner.clean(html, clean, TestWords.ENGLISH)
        assertEquals("Useful reporting with enough detail.", result.text)
    }

    @Test
    fun `anywhere cut removes text and keeps the formatting around it`() {
        val clean = Clean(
            anywhere = listOf(BlockOp(cut = RecipePattern("""\{\{[^{}]*\}\}"""))),
            tidy = TestWords.noTidy()
        )
        val html = """
            <p>Body {{views}} with <strong>bold words</strong> and a
              <a href="/source">source</a> <img src="/chart.png">.</p>
        """.trimIndent()
        val result = BodyCleaner.clean(html, clean, TestWords.ENGLISH, baseUrl = baseUrl)
        assertEquals("Body with bold words and a source .", result.text)
        assertTrue(result.html.contains("<strong>bold words</strong>"))
        assertTrue(result.html.contains("https://news.example/source"))
        assertTrue(result.html.contains("https://news.example/chart.png"))
    }

    @Test
    fun `publisher html loses scripts forms event handlers and unsafe links`() {
        val html = """
            <p>Report body <a href="javascript:steal()" onclick="steal()">bad</a>
              <a href="/safe">good</a> <a href="mailto:desk@example.com">mail</a>
              <img src="data:image/png;base64,AAAA" onerror="steal()">
              <img src="/lead.jpg">
            </p>
            <script>alert('x')</script>
            <form action="/send"><input name="q"></form>
        """.trimIndent()
        val result = BodyCleaner.clean(
            html,
            TestWords.plain(),
            TestWords.ENGLISH,
            baseUrl = baseUrl
        )
        assertFalse(result.html.contains("alert"))
        assertFalse(result.html.contains("javascript:"))
        assertFalse(result.html.contains("onclick"))
        assertFalse(result.html.contains("onerror"))
        assertFalse(result.html.contains("mailto:"))
        assertFalse(result.html.contains("data:image"))
        assertFalse(result.html.contains("<form"))
        assertFalse(result.html.contains("<script"))
        assertTrue(result.html.contains("https://news.example/safe"))
        assertTrue(result.html.contains("https://news.example/lead.jpg"))
        assertEquals("Report body bad good mail", result.text)
    }

    @Test
    fun `Sinhala and Tamil bodies keep their sentences`() {
        val html = """
            <p>මෙය පරීක්ෂණයකට ලියූ කල්පිත වාක්‍යයකි.</p>
            <p>இது ஒரு சோதனைக்காக எழுதிய கற்பனையான வாக்கியம்.</p>
        """.trimIndent()
        val result = BodyCleaner.clean(html, RecipeDefaults.CLEAN, TestWords.ENGLISH)
        assertEquals(
            "මෙය පරීක්ෂණයකට ලියූ කල්පිත වාක්‍යයකි. இது ஒரு சோதனைக்காக எழுதிய கற்பனையான வாக்கியம்.",
            result.text
        )
    }

    @Test
    fun `the forty percent guard counts letters in any script`() {
        val long = "මෙය පරීක්ෂණයකට ලියූ කල්පිත වාක්‍යයකි. ".repeat(4)
        val html = "<div class=\"share-box\">$long</div><p>කෙටි පුවත.</p>"
        val result = BodyCleaner.clean(
            html,
            TestWords.plain(removeWords = listOf("share")),
            TestWords.ENGLISH
        )
        assertTrue(result.text.contains("මෙය පරීක්ෂණයකට"))
        assertTrue(result.skips.any { it.reason == SkipReason.OVER_40_PERCENT })
    }
}
