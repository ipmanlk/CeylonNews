package xyz.navinda.ceylonnews.ingest.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleBlockConverter
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleQuality
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleImage
import xyz.navinda.ceylonnews.ingest.recipe.MaxPhrases
import xyz.navinda.ceylonnews.ingest.recipe.Quality

class ArticleQualityTest {
    private val support = ArticleTestSupport
    private val url = "https://example.lk/news/42/harbour"
    private val sentenceEnds = listOf(".", "!", "?", "\u2026")
    private val phrasePatterns = ArticleLanguageCache(support.words("en"), emptyMap())
        .get("en")!!
        .phrasePatterns

    private fun reason(
        html: String,
        quality: Quality = Quality(
            minCharsSelected = 1,
            needsSentence = true,
            maxLinkShare = 0.5,
            imageCredit = 50,
            embedCredit = 200,
            maxPhrases = MaxPhrases("related", 1)
        ),
        readable: Boolean = false,
        ends: List<String> = sentenceEnds,
        patterns: Map<String, List<com.google.re2j.Pattern?>> = phrasePatterns
    ): String? {
        val blocks = ArticleBlockConverter.convert(html, url)
        val text = ArticleBlockConverter.plainText(blocks)
        return ArticleQuality.failureReason(
            quality = quality,
            readable = readable,
            blocks = blocks,
            text = text,
            cleanedHtml = html,
            sentenceEnds = ends,
            phrasePatterns = patterns,
            tick = {}
        )
    }

    @Test
    fun `link share above the limit fails and ordinary links pass`() {
        val linked = """
            <p><a href="https://example.lk/other">A long linked phrase with many words inside
            it</a>.</p>
            <p>Short.</p>
        """.trimIndent()
        val normal = """
            <p>A ordinary report paragraph with its own sentence.</p>
            <p><a href="https://example.lk/source">Source</a></p>
        """.trimIndent()
        val quality = Quality(minCharsSelected = 1, maxLinkShare = 0.4, needsSentence = true)

        assertEquals("link_share", reason(linked, quality))
        assertNull(reason(normal, quality))
    }

    @Test
    fun `needs sentence requires a sentence ending`() {
        val quality = Quality(minCharsSelected = 1, needsSentence = true)
        val looseQuality = quality.copy(needsSentence = false)

        assertEquals("no_sentence", reason("<p>Text without punctuation ending</p>", quality))
        assertNull(reason("<p>Text without punctuation ending</p>", looseQuality))
        assertNull(reason("<p>A complete sentence ends here.</p>", quality))
    }

    @Test
    fun `image credit adds to the length only for a substantive image`() {
        val paragraph = "<p>The report describes repairs to the harbour gate and nearby road.</p>"
        val noImage = ArticleBlockConverter.plainText(
            ArticleBlockConverter.convert(paragraph, url)
        )
        val base = noImage.codePointCount(0, noImage.length)
        val quality = Quality(
            minCharsSelected = base + 20,
            needsSentence = true,
            imageCredit = 50
        )
        val largeImage = paragraph +
            """<img src="https://cdn.example.lk/photo.jpg" width="500" height="320" alt="Photo">"""
        val tinyImage = paragraph +
            """<img src="https://cdn.example.lk/photo.jpg" width="120" height="120" alt="Photo">"""

        assertNull(reason(largeImage, quality))
        assertEquals("short", reason(tinyImage, quality))
        assertEquals("short", reason(largeImage, quality.copy(imageCredit = 0)))
    }

    @Test
    fun `embed credit adds to the length for a video embed`() {
        val html = """
            <p>The report describes repairs to the harbour gate and nearby road.</p>
            <iframe src="https://www.youtube.com/embed/abc12345678" title="Clip"></iframe>
        """.trimIndent()
        val text = ArticleBlockConverter.plainText(ArticleBlockConverter.convert(html, url))
        val base = text.codePointCount(0, text.length)
        val quality = Quality(
            minCharsSelected = base + 50,
            needsSentence = true,
            embedCredit = 200
        )

        assertNull(reason(html, quality))
        assertEquals("short", reason(html, quality.copy(embedCredit = 0)))
    }

    @Test
    fun `max phrases counts distinct matching patterns on text blocks`() {
        val english = support.words("en").copy(
            phrases = mapOf(
                "related" to listOf("(?i)related stories", "(?i)latest news")
            )
        )
        val plan = ArticleLanguageCache(english, emptyMap()).get("en")!!
        val quality = Quality(
            minCharsSelected = 10,
            needsSentence = true,
            maxPhrases = MaxPhrases("related", 1)
        )
        val one = "<p>Related stories appear beside the report.</p>"
        val two = """
            <p>Related stories appear beside the report.</p>
            <p>Latest news follows the report.</p>
        """.trimIndent()
        val spanBlocks = """
            <p>Related stories stop at the edge of this block.</p>
            <p>Latest news begins in another block.</p>
        """.trimIndent()

        assertNull(reason(one, quality, patterns = plan.phrasePatterns))
        assertEquals("phrases", reason(two, quality, patterns = plan.phrasePatterns))
        assertEquals("phrases", reason(spanBlocks, quality, patterns = plan.phrasePatterns))
    }

    @Test
    fun `readable bodies use min chars while other bodies use selected minimum`() {
        val html = "<p>" + "word ".repeat(12) + "finished.</p>"
        val text = ArticleBlockConverter.plainText(ArticleBlockConverter.convert(html, url))
        val base = text.codePointCount(0, text.length)
        val quality = Quality(
            minChars = base + 20,
            minCharsSelected = 1,
            needsSentence = true
        )

        assertEquals("short", reason(html, quality, readable = true))
        assertNull(reason(html, quality, readable = false))
    }

    @Test
    fun `failed quality moves to the next from entry`() {
        val pageHtml = support.pageHtml(
            body = """
                <p><a href="https://example.lk/other">A very long linked phrase carrying almost
                all of the page text</a>.</p>
            """.trimIndent()
        )
        val recipe = support.recipe(
            from = listOf(support.page(), support.excerpt()),
            image = ArticleImage(from = emptyList()),
            quality = Quality(
                minCharsSelected = 1,
                maxLinkShare = 0.3,
                needsSentence = true
            )
        )
        val runner = support.runner()

        val fallback = runner.process(
            recipe,
            RawArticle(
                url = url,
                content = pageHtml,
                excerpt = "A clean plain excerpt.",
                kind = null
            )
        )
        assertTrue(fallback is ArticleResult.Success)
        assertEquals(ArticleAs.EXCERPT, (fallback as ArticleResult.Success).source)

        val pageOnly = runner.process(
            support.recipe(
                image = ArticleImage(from = emptyList()),
                quality = Quality(
                    minCharsSelected = 1,
                    maxLinkShare = 0.3,
                    needsSentence = true
                )
            ),
            RawArticle(url = url, content = pageHtml, kind = ArticleAs.PAGE)
        )
        assertTrue(pageOnly is ArticleResult.Failed)
        val failure = pageOnly as ArticleResult.Failed
        assertEquals("link_share", failure.detail)
        assertTrue(failure.tried.contains("page:link_share"))
    }
}
