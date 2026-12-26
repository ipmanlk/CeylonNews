package xyz.navinda.ceylonnews.ingest.clean

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.QualityGateConfig
import xyz.navinda.ceylonnews.ingest.config.ReplaceRule
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.config.TextField
import xyz.navinda.ceylonnews.ingest.config.ValidationConfig
import xyz.navinda.ceylonnews.ingest.config.ValidationField
import xyz.navinda.ceylonnews.ingest.config.ValidationRule
import xyz.navinda.ceylonnews.ingest.config.ValidationRuleType
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleBlockConverter
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.engine.text.Text
import xyz.navinda.ceylonnews.ingest.extraction.ExtractedArticlePage

class ArticlePipelineTest {
    @Test
    fun `pipeline cleans blocks excerpt and detects language`() {
        val story = "A complete report describes useful details about the event. ".repeat(8)
        val page = page(
            title = "Breaking: story - Daily Mirror",
            html = "<div id=\"content-body\"><h2>Breaking: story</h2><p>$story</p></div>"
        )
        val source = source(language = "si", gate = QualityGateConfig(disabled = true))

        val prepared = ArticlePipeline.prepare(page, source)

        assertTrue(prepared.accepted)
        assertEquals("Breaking: story", prepared.title)
        assertEquals("mismatch", prepared.languageSource)
        assertEquals("en", prepared.language)
        assertFalse(prepared.blocksJson.isBlank())
        assertFalse(prepared.bodyText.startsWith("Breaking: story"))
        assertTrue(prepared.excerpt.length <= Text.EXCERPT_LENGTH)
    }

    @Test
    fun `pipeline applies source replacement before cleanup`() {
        val page = page(
            title = "Original title",
            html = "<p>Replacement phrase appears in this complete sentence.</p>"
        )
        val source = source().copy(
            transformation = xyz.navinda.ceylonnews.ingest.config.TransformationConfig(
                replace = listOf(
                    ReplaceRule(
                        field = TextField.Title,
                        pattern = "Original",
                        replacement = "Updated"
                    )
                )
            )
        )

        assertEquals("Updated title", ArticlePipeline.prepare(page, source).title)
    }

    @Test
    fun `pipeline rejects skip matches and short body quality failures`() {
        val skipSource = source().copy(
            validation = ValidationConfig(
                skip = listOf(
                    ValidationRule(
                        field = ValidationField.Title,
                        type = ValidationRuleType.Contains,
                        value = "duplicate"
                    )
                )
            )
        )
        val duplicate = ArticlePipeline.prepare(
            page("Duplicate headline", "<p>Useful text.</p>"),
            skipSource
        )
        assertEquals("skip rule matched: contains on title", duplicate.rejectionReason)

        val shortSource = source(gate = QualityGateConfig(minTextLength = 300))
        val short = ArticlePipeline.prepare(
            page("Short headline", "<p>Only one short sentence.</p>"),
            shortSource
        )
        assertEquals("short_text", short.rejectionReason)
    }

    @Test
    fun `short publisher feed content remains available as a feed-only article`() {
        val feedPage = page("Brief news", "<p>A short publisher summary.</p>").copy(
            extractor = "feed"
        )

        val prepared = ArticlePipeline.prepare(
            feedPage,
            source(gate = QualityGateConfig(minTextLength = 300))
        )

        assertTrue(prepared.accepted)
        assertEquals("feed", prepared.extractor)
        assertEquals("A short publisher summary.", prepared.bodyText)
    }

    @Test
    fun `a scoped short brief keeps both of its sentences`() {
        val brief = "The first sentence reports the main development. " +
            "The second sentence adds the response from the department."
        val scoped = page(
            "Short brief",
            "<div id=\"content-body\"><p>$brief</p></div>"
        ).copy(extractor = "selector")

        val prepared = ArticlePipeline.prepare(scoped, source())

        assertTrue(prepared.accepted)
        assertEquals("selector", prepared.extractor)
        assertEquals(brief, prepared.bodyText)
    }

    @Test
    fun `quality rejected publisher page falls back to its feed summary`() {
        val articlePage = page("Brief news", "<p>Only one short sentence.</p>")
        val feedPage = page("Brief news", "<p>A short publisher summary.</p>").copy(
            extractor = "feed"
        )

        val prepared = ArticlePipeline.prepare(
            articlePage,
            source(gate = QualityGateConfig(minTextLength = 300)),
            feedFallbackPage = feedPage
        )

        assertTrue(prepared.accepted)
        assertEquals("feed", prepared.extractor)
        assertEquals("A short publisher summary.", prepared.bodyText)
    }

    @Test
    fun `quality rejected publisher page falls back to its metadata excerpt`() {
        val articlePage = page("Brief news", "<p>Only one short sentence.</p>").copy(
            excerpt = "A publisher description that is shorter than the full article body."
        )

        val prepared = ArticlePipeline.prepare(
            articlePage,
            source(gate = QualityGateConfig(minTextLength = 300))
        )

        assertTrue(prepared.accepted)
        assertEquals("summary", prepared.extractor)
        assertEquals(articlePage.excerpt, prepared.bodyText)
    }

    @Test
    fun `document gallery counts as content while a single image does not`() {
        val source = source().copy(
            validation = ValidationConfig(
                require = listOf(
                    ValidationRule(
                        field = ValidationField.Body,
                        type = ValidationRuleType.MinLength,
                        value = "200"
                    )
                )
            ),
            qualityGate = QualityGateConfig(minTextLength = 200)
        )
        val gallery = (1..3).joinToString("") { page ->
            "<img src=\"https://news.example/document-$page.jpg\" width=\"800\" height=\"1100\">"
        }
        val singleImage =
            "<img src=\"https://news.example/document.jpg\" width=\"800\" height=\"1100\">"
        val smallImages = (1..3).joinToString("") { image ->
            "<img src=\"https://news.example/logo-$image.jpg\" width=\"246\" height=\"66\">"
        }
        val shortText = "Cabinet meeting decisions ".repeat(3)

        val preparedGallery = ArticlePipeline.prepare(
            page(
                "Cabinet decisions",
                "<div><p>$shortText</p>$gallery</div>"
            ),
            source
        )
        val preparedSingleImage = ArticlePipeline.prepare(
            page(
                "Cabinet decisions",
                "<div><p>$shortText</p>$singleImage</div>"
            ),
            source
        )
        val preparedSmallImages = ArticlePipeline.prepare(
            page("Cabinet decisions", "<div><p>$shortText</p>$smallImages</div>"),
            source
        )

        assertTrue(preparedGallery.rejectionReason.orEmpty(), preparedGallery.accepted)
        assertEquals(
            3,
            ArticleBlockConverter.convert(preparedGallery.bodyHtml, preparedGallery.canonicalUrl)
                .filterIsInstance<ArticleContentBlock.Image>()
                .size
        )
        assertFalse(preparedSingleImage.accepted)
        assertFalse(preparedSmallImages.accepted)
    }

    @Test
    fun `validation regex honours the case sensitivity flag`() {
        val rule = ValidationRule(
            field = ValidationField.Title,
            type = ValidationRuleType.Regex,
            pattern = "^breaking"
        )
        val insensitive = source(gate = QualityGateConfig(disabled = true)).copy(
            validation = ValidationConfig(skip = listOf(rule))
        )
        val sensitive = source(gate = QualityGateConfig(disabled = true)).copy(
            validation = ValidationConfig(skip = listOf(rule.copy(caseSensitive = true)))
        )
        val page = page("Breaking report", "<p>A complete report describes useful details.</p>")

        assertEquals(
            "skip rule matched: regex on title",
            ArticlePipeline.prepare(page, insensitive).rejectionReason
        )
        assertNull(ArticlePipeline.prepare(page, sensitive).rejectionReason)
    }

    private fun source(
        language: String = "en",
        gate: QualityGateConfig? = null
    ) = SourceLanguage(
        language = language,
        discovery = DiscoveryConfig(
            type = DiscoveryType.Rss,
            url = "https://news.example/feed.xml"
        ),
        qualityGate = gate
    )

    private fun page(title: String, html: String) = ExtractedArticlePage(
        title = title,
        canonicalUrl = "https://news.example/story",
        excerpt = null,
        publishedRaw = null,
        updatedRaw = null,
        image = null,
        bodyHtml = html,
        extractor = "fixture"
    )
}
