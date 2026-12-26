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
            <p>Useful reporting with enough detail for readers to follow the story across the
              island and understand every step taken by the council after the meeting ended.</p>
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
    fun `remove_words matches together over forty percent are kept and reported`() {
        val html = """
            <p>A useful intro sentence with enough detail for readers to follow the story.</p>
            <div class="share-box">Share this first block with every friend and every group you
              know so that the whole town reads it before the evening news.</div>
            <div class="share-box">Share this second block with every friend and every group you
              know so that the whole town reads it before the evening news.</div>
            <div class="share-box">Share this third block with every friend and every group you
              know so that the whole town reads it before the evening news.</div>
        """.trimIndent()
        val result = BodyCleaner.clean(
            html,
            TestWords.plain(removeWords = listOf("share")),
            TestWords.ENGLISH
        )
        assertTrue(result.text.contains("A useful intro sentence"))
        assertTrue(result.text.contains("Share this first block"))
        assertTrue(result.text.contains("Share this second block"))
        assertTrue(result.text.contains("Share this third block"))
        assertEquals(1, result.skips.size)
        val skip = result.skips.first()
        assertEquals("remove_words", skip.step)
        assertEquals("share", skip.rule)
        assertEquals(SkipReason.OVER_40_PERCENT, skip.reason)
        assertTrue((skip.share ?: 0.0) > 0.4)
        assertFalse(result.failed)
    }

    @Test
    fun `different remove_words matches together over forty percent are kept`() {
        val html = """
            <p>A useful intro sentence with enough detail for readers to follow the story.</p>
            <div class="share-box">Share this block with every friend and every group you know so
              that the whole town reads it before the evening news.</div>
            <div class="comment-box">Comment on this block with every friend and every group you
              know so that the whole town reads it before the evening news.</div>
        """.trimIndent()
        val result = BodyCleaner.clean(
            html,
            TestWords.plain(removeWords = listOf("share", "comment")),
            TestWords.ENGLISH
        )
        assertTrue(result.text.contains("Share this block"))
        assertTrue(result.text.contains("Comment on this block"))
        assertEquals(1, result.skips.size)
        assertEquals("remove_words", result.skips.first().step)
        assertEquals("share,comment", result.skips.first().rule)
        assertEquals(SkipReason.OVER_40_PERCENT, result.skips.first().reason)
        assertTrue((result.skips.first().share ?: 0.0) > 0.4)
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
    fun `Elementor paragraph widgets keep their text with the defaults`() {
        val html = """
            <div class="elementor elementor-123">
              <div class="elementor-section elementor-top-section">
                <div class="elementor-container elementor-column-gap-default">
                  <div class="elementor-column elementor-col-100">
                    <div class="elementor-widget-wrap elementor-element-populated">
                      <div class="elementor-widget elementor-widget-text-editor">
                        <div class="elementor-widget-container">
                          <p>First paragraph built with Elementor and kept as article text.</p>
                        </div>
                      </div>
                      <div class="elementor-widget elementor-widget-text-editor">
                        <div class="elementor-widget-container">
                          <p>Second paragraph built with Elementor and kept as article text.</p>
                        </div>
                      </div>
                      <div class="elementor-widget elementor-widget-text-editor">
                        <div class="elementor-widget-container">
                          <p>Third paragraph built with Elementor and kept as article text.</p>
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </div>
        """.trimIndent()
        val result = BodyCleaner.clean(html, RecipeDefaults.CLEAN, TestWords.ENGLISH)
        assertTrue(result.text.contains("First paragraph built with Elementor"))
        assertTrue(result.text.contains("Second paragraph built with Elementor"))
        assertTrue(result.text.contains("Third paragraph built with Elementor"))
        assertTrue(result.skips.isEmpty())
        assertFalse(result.failed)
    }

    @Test
    fun `a normal WordPress body keeps its article and drops its chrome`() {
        val html = """
            <article class="post-123 post type-post status-publish format-standard hentry category-news">
              <div class="entry-content">
                <p>The first paragraph of a normal WordPress article stays with the reader.</p>
                <figure class="wp-block-image size-large"><img src="/photo.jpg" alt="Scene"></figure>
                <p>The second paragraph of the article also stays in the cleaned body.</p>
                <div class="share-buttons"><a href="/share">Share this story</a></div>
                <div class="post-tags"><a href="/tag/news">Tags: news</a></div>
              </div>
            </article>
        """.trimIndent()
        val result = BodyCleaner.clean(html, RecipeDefaults.CLEAN, TestWords.ENGLISH)
        assertTrue(result.text.contains("The first paragraph of a normal WordPress article"))
        assertTrue(result.text.contains("The second paragraph of the article"))
        assertFalse(result.text.contains("Share this story"))
        assertFalse(result.text.contains("Tags: news"))
        assertTrue(result.skips.isEmpty())
        assertFalse(result.failed)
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
