package xyz.navinda.ceylonnews.ingest.extraction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.ContentConfig
import xyz.navinda.ceylonnews.ingest.config.ExtractionConfig
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleBlockConverter
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.time.TimeSource

class ArticleExtractorTest {
    private val url = "https://news.example/article/one"

    @Test
    fun `selector extraction applies scope prune metadata and repeated hero removal`() {
        val html = """
            <html><head>
              <link rel="canonical" href="https://news.example/article/one?utm_source=home">
              <meta property="article:published_time" content="2026-12-04T08:00:00Z">
              <meta property="og:description" content="Story summary">
            </head><body>
              <main><h1>Story headline</h1>
                <div class="article-body"><h2>Story headline</h2>
                  <p>A complete news sentence with useful detail for readers.</p>
                  <div class="social">Share this story</div>
                  <img src="/lead.jpg" width="800" height="500">
                </div>
              </main>
            </body></html>
        """.trimIndent()
        val config = ExtractionConfig(
            content = ContentConfig(
                scopeSelector = ".article-body",
                titleSelector = "main h1",
                pruneSelector = ".social"
            )
        )

        val article = ArticleExtractor.extract(html, url, config)

        assertEquals("Story headline", article.title)
        assertEquals("https://news.example/article/one", article.canonicalUrl)
        assertEquals("Story summary", article.excerpt)
        assertEquals("2026-12-04T08:00:00Z", article.publishedRaw)
        assertEquals(TimeSource.PageMeta, article.publishedSource)
        assertEquals("selector", article.extractor)
        assertNotNull(article.image)
        assertFalse(article.bodyHtml.contains("Share this story"))
        assertFalse(article.bodyHtml.contains("lead.jpg"))
        assertTrue(article.bodyHtml.contains("complete news sentence"))
    }

    @Test
    fun `a blank configured scope fails instead of storing the page shell`() {
        val html = """
            <html><body>
              <article><h1>Template change</h1>
                <div class="article-body"></div>
                <p>${"A substantial sentence for the reader. ".repeat(12)}</p>
              </article>
            </body></html>
        """.trimIndent()
        val config = ExtractionConfig(
            content = ContentConfig(scopeSelector = ".article-body")
        )

        assertThrows(ArticleExtractionException::class.java) {
            ArticleExtractor.extract(html, url, config)
        }
    }

    @Test
    fun `readability extraction drops page footer chrome before scoring`() {
        val html = """
            <html><body>
              <article><h1>Footer test headline</h1>
                <p>${"A substantial sentence for the reader. ".repeat(12)}</p>
                <p>${"Additional reporting details. ".repeat(12)}</p>
              </article>
              <footer class="site-footer">
                <p>Upali Newspapers (Private) Limited &copy; 2026 All Rights Reserved.</p>
                <a href="https://news.example/contact">Contact Us</a>
              </footer>
            </body></html>
        """.trimIndent()

        val article = ArticleExtractor.extract(html, url, ExtractionConfig())

        assertTrue(article.bodyHtml.contains("substantial sentence"))
        assertFalse(article.bodyHtml.contains("All Rights Reserved"))
        assertFalse(article.bodyHtml.contains("Contact Us"))
    }

    @Test
    fun `prune selector removes chrome before readability scoring`() {
        val html = """
            <html><body>
              <article><h1>Chrome test headline</h1>
                <p>${"A substantial sentence for the reader. ".repeat(12)}</p>
                <p>${"Additional reporting details. ".repeat(12)}</p>
              </article>
              <div class="site-chrome"><p>All Rights Reserved.</p></div>
            </body></html>
        """.trimIndent()
        val config = ExtractionConfig(
            content = ContentConfig(pruneSelector = ".site-chrome")
        )

        val article = ArticleExtractor.extract(html, url, config)

        assertTrue(article.bodyHtml.contains("substantial sentence"))
        assertFalse(article.bodyHtml.contains("All Rights Reserved"))
    }

    @Test
    fun `readability extraction uses structured page metadata`() {
        val html = """
            <html><head>
              <script type="application/ld+json">
                {"@type":"NewsArticle","headline":"Schema headline",
                 "datePublished":"2026-12-04T09:00:00Z",
                 "dateModified":"2026-12-04T09:30:00Z"}
              </script>
            </head><body>
              <article><h1>Schema headline</h1>
                <p>${"A substantial sentence for the reader. ".repeat(12)}</p>
                <p>${"Additional reporting details. ".repeat(12)}</p>
              </article>
            </body></html>
        """.trimIndent()

        val article = ArticleExtractor.extract(html, url, ExtractionConfig())

        assertEquals("Schema headline", article.title)
        assertEquals("2026-12-04T09:00:00Z", article.publishedRaw)
        assertEquals("2026-12-04T09:30:00Z", article.updatedRaw)
        assertEquals(TimeSource.PageJsonLd, article.publishedSource)
        assertEquals(TimeSource.PageJsonLd, article.updatedSource)
        assertEquals(ArticleExtractor.EXTRACTION_VERSION, article.extractionVersion)
        assertEquals("readability4j", article.extractor)
        assertTrue(article.bodyHtml.contains("substantial sentence"))
    }

    @Test
    fun `videos survive readability figures lazy placeholders and noscript fallbacks`() {
        val html = """
            <html><head><title>Video story</title></head><body>
              <article><h1>Video story</h1>
                <p>${"A substantial sentence for the reader. ".repeat(12)}</p>
                <figure class="wp-block-embed"><div class="wrapper">
                  <iframe title="Direct clip" src="https://www.youtube.com/embed/70cVxeKKGWg?feature=oembed"></iframe>
                </div></figure>
                <p>${"Additional reporting details. ".repeat(12)}</p>
                <figure class="wp-block-embed is-provider-youtube"><div class="wrapper">
                  <div class="rll-youtube-player" data-src="https://www.youtube.com/embed/lazy1234567"></div>
                  <noscript><iframe title="Lazy clip" src="https://www.youtube.com/embed/lazy1234567?feature=oembed"></iframe></noscript>
                </div></figure>
                <lite-youtube videoid="lite1234567" title="Lite clip"></lite-youtube>
                <img data-src="https://example.com/photo.jpg" src="data:image/gif;base64,R0lGOD">
              </article>
            </body></html>
        """.trimIndent()

        val article = ArticleExtractor.extract(html, url, ExtractionConfig())
        val blocks = ArticleBlockConverter.convert(article.bodyHtml, url)
        val embeds = blocks.filterIsInstance<ArticleContentBlock.Embed>()

        assertEquals(3, embeds.size)
        assertEquals(
            setOf(
                "https://www.youtube.com/watch?v=70cVxeKKGWg",
                "https://www.youtube.com/watch?v=lazy1234567",
                "https://www.youtube.com/watch?v=lite1234567"
            ),
            embeds.map { it.url }.toSet()
        )
        assertFalse(article.bodyHtml.contains("cnvideomarker"))
    }

    @Test
    fun `videos outside the article container are not appended to the body`() {
        val html = """
            <html><body>
              <article><h1>Short story</h1>
                <p>${"A substantial sentence for the reader. ".repeat(12)}</p>
              </article>
              <aside>
                <iframe src="https://www.youtube.com/embed/UzF8v2VY7gk"></iframe>
                <iframe src="https://www.youtube.com/embed/K6xUEv6BmFI"></iframe>
              </aside>
            </body></html>
        """.trimIndent()

        val article = ArticleExtractor.extract(html, url, ExtractionConfig())

        assertFalse(article.bodyHtml.contains("youtube.com"))
    }

    @Test
    fun `a configured scope keeps videos inside that scope only`() {
        val html = """
            <html><body>
              <article><h1>Scoped story</h1>
                <div class="story-body">
                  <p>${"A substantial sentence for the reader. ".repeat(12)}</p>
                  <iframe src="https://www.youtube.com/embed/70cVxeKKGWg"></iframe>
                </div>
                <aside><iframe src="https://www.youtube.com/embed/K6xUEv6BmFI"></iframe></aside>
              </article>
            </body></html>
        """.trimIndent()

        val article = ArticleExtractor.extract(
            html,
            url,
            ExtractionConfig(
                content = ContentConfig(scopeSelector = ".story-body")
            )
        )

        assertTrue(article.bodyHtml.contains("70cVxeKKGWg"))
        assertFalse(article.bodyHtml.contains("K6xUEv6BmFI"))
    }

    @Test
    fun `a missing configured scope falls back to the article container`() {
        val html = """
            <html><body>
              <article><h1>Fallback headline</h1>
                <p>${"A substantial sentence for the reader. ".repeat(12)}</p>
              </article>
            </body></html>
        """.trimIndent()

        val article = ArticleExtractor.extract(
            html,
            url,
            ExtractionConfig(content = ContentConfig(scopeSelector = ".missing"))
        )

        assertTrue(article.bodyHtml.contains("substantial sentence"))
        assertTrue(article.extractor in setOf("readability4j", "readability-fallback"))
    }

    @Test
    fun `configured image selector participates in image selection`() {
        val html = """
            <html><head><meta name="lead" content="https://cdn.example/lead.jpg"></head>
            <body><h1>Headline</h1><main class="article"><p>${"Useful report. ".repeat(
            20
        )}</p></main></body>
            </html>
        """.trimIndent()
        val article = ArticleExtractor.extract(
            html,
            url,
            ExtractionConfig(content = ContentConfig(imageSelector = "meta[name=lead]"))
        )

        assertEquals("https://cdn.example/lead.jpg", article.image?.url)
        assertEquals("configured", article.image?.source)
    }

    @Test
    fun `a canonical URL outside the publisher falls back to the fetched URL`() {
        val html = """
            <html><head>
              <link rel="canonical" href="https://other.example/claimed/story">
            </head><body>
              <article><h1>Claimed story</h1>
                <p>${"A substantial sentence for the reader. ".repeat(12)}</p>
              </article>
            </body></html>
        """.trimIndent()

        val article = ArticleExtractor.extract(
            html,
            url,
            ExtractionConfig(),
            canonicalHost = "news.example"
        )

        assertEquals(url, article.canonicalUrl)
    }

    @Test
    fun `a same publisher canonical URL is kept and upgraded to https`() {
        val html = """
            <html><head>
              <link rel="canonical" href="http://www.news.example/article/one?utm_source=home">
            </head><body>
              <article><h1>Canonical story</h1>
                <p>${"A substantial sentence for the reader. ".repeat(12)}</p>
              </article>
            </body></html>
        """.trimIndent()

        val article = ArticleExtractor.extract(
            html,
            url,
            ExtractionConfig(),
            canonicalHost = "news.example"
        )

        assertEquals("https://www.news.example/article/one", article.canonicalUrl)
    }
}
