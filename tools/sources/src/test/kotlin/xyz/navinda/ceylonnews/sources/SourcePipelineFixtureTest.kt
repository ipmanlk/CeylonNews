package xyz.navinda.ceylonnews.sources

import java.io.File
import java.net.URI
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.clean.ArticlePipeline
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.SourceBundleLoader
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.config.UrlRuleType
import xyz.navinda.ceylonnews.ingest.discovery.FeedEntry
import xyz.navinda.ceylonnews.ingest.discovery.FeedParser
import xyz.navinda.ceylonnews.ingest.discovery.HtmlDiscovery
import xyz.navinda.ceylonnews.ingest.discovery.UrlRules
import xyz.navinda.ceylonnews.ingest.extraction.ArticleExtractor

class SourcePipelineFixtureTest {
    @Test
    fun `News lk English listing discovers card images from current markup`() {
        val bundleFile = File(checkNotNull(System.getProperty("sourceBundlePath")))
        val newsEnglish = SourceBundleLoader.parse(bundleFile.readText())
            .sources
            .single { it.id == "news-lk" }
            .languages
            .single { it.language == "en" }
        val html = """
            <article class="item column-1">
              <div class="article-body">
                <div class="category-name"><a href="/news">News</a></div>
                <div class="article-header">
                  <h2><a href="/news/road-closed-after-flooding">Road Closed After Flooding</a></h2>
                </div>
                <a href="javascript:void(0);">Bookmark</a>
                <div class="newsberg-article-image itemtype-standard">
                  <a href="/news/road-closed-after-flooding">
                    <div class="article-intro-image">
                      <img src="/images/2026/12/07/road-closed-thumbnail.jpg"
                        alt="Road Closed After Flooding" itemprop="thumbnailUrl">
                    </div>
                  </a>
                </div>
              </div>
            </article>
        """.trimIndent()

        val article = HtmlDiscovery.parse(html, newsEnglish.discovery.url, newsEnglish.discovery)
            .single()

        assertEquals("Road Closed After Flooding", article.title)
        assertEquals("https://news.lk/news/road-closed-after-flooding", article.url)
        assertEquals(
            "https://news.lk/images/2026/12/07/road-closed-thumbnail.jpg",
            article.imageUrl
        )
    }

    @Test
    fun `BBC Tamil listing excludes the privacy policy link`() {
        val bundleFile = File(checkNotNull(System.getProperty("sourceBundlePath")))
        val tamil = SourceBundleLoader.parse(bundleFile.readText())
            .sources
            .single { it.id == "bbc" }
            .languages
            .single { it.language == "ta" }
        val html = """
            <a href="https://www.bbc.com/tamil/articles/cgme0ml382zo">
              தனியுரிமை கொள்கை
            </a>
            <a href="https://www.bbc.com/tamil/articles/cnewstory1234">
              இலங்கையில் புதிய செய்தி
            </a>
        """.trimIndent()

        val articles = HtmlDiscovery.parse(html, tamil.discovery.url, tamil.discovery)

        assertEquals(1, articles.size)
        assertEquals(
            "https://www.bbc.com/tamil/articles/cnewstory1234",
            articles.single().url
        )
    }

    @Test
    fun `all source language pipelines pass synthetic discovery and extraction fixtures`() =
        runBlocking {
            val bundleFile = File(checkNotNull(System.getProperty("sourceBundlePath")))
            val bundle = SourceBundleLoader.parse(bundleFile.readText())
            val pipelines = bundle.sources.flatMap { source ->
                source.languages.map { language -> source.id to language }
            }

            assertEquals(45, bundle.sources.size)
            assertEquals(57, pipelines.size)
            assertEquals(
                12,
                pipelines.count { (_, language) ->
                    language.discovery.browser || language.extraction.browser
                }
            )

            pipelines.forEachIndexed { index, (sourceId, language) ->
                val context = "$sourceId/${language.language}"
                val discovery = discoverFixture(language, index)
                assertEquals("$context title", FIXTURE_TITLE, discovery.first)
                assertNotNull("$context image", discovery.second)

                val page = try {
                    ArticleExtractor.extract(
                        articleFixture(sourceId, language),
                        discovery.third,
                        language.extraction,
                        fallbackTitle = FIXTURE_TITLE,
                        fallbackImage = discovery.second
                    )
                } catch (exception: Exception) {
                    throw AssertionError("$context extraction fixture failed", exception)
                }
                assertTrue("$context excerpt", page.excerpt.orEmpty().isNotBlank())
                assertTrue("$context body", page.bodyHtml.length > MIN_BODY_LENGTH)
                assertNotNull("$context image", page.image)
                if (language.extraction.content.scopeSelector != null) {
                    assertFalse("$context prune", page.bodyHtml.contains(PRUNE_SENTINEL))
                }

                val prepared = ArticlePipeline.prepare(page, language)
                assertTrue("$context gate: ${prepared.rejectionReason}", prepared.accepted)
                assertEquals("$context language", language.language, prepared.language)
                assertTrue("$context body text", prepared.bodyText.length > MIN_BODY_LENGTH)
                val blocks = Json.parseToJsonElement(prepared.blocksJson) as JsonArray
                assertTrue("$context blocks", blocks.isNotEmpty())
            }
        }

    @Test
    fun `Sinhala Derana uses page metadata for thumbnail gaps`() {
        val bundleFile = File(checkNotNull(System.getProperty("sourceBundlePath")))
        val derana = SourceBundleLoader.parse(bundleFile.readText())
            .sources
            .single { it.id == "derana" }
        val sinhala = derana.languages.single { it.language == "si" }

        assertNotNull(sinhala.discovery.thumbnailListing)
        assertTrue(sinhala.discovery.thumbnailPage)
    }

    private suspend fun discoverFixture(
        language: SourceLanguage,
        index: Int
    ): Triple<String, String?, String> {
        val config = language.discovery
        return when (config.type) {
            DiscoveryType.Html -> {
                val imageUrl = "https://cdn.fixture.test/$index.jpg"
                val withUrls = config.linkSelectors.mapIndexed { selectorIndex, selector ->
                    selectorNode(
                        selector,
                        "<span>$FIXTURE_TITLE</span><img src=\"$imageUrl\">",
                        leafAttributes = " href=\"${syntheticArticleHref(config, selectorIndex)}\""
                    )
                }.joinToString("\n")
                val entries = HtmlDiscovery.parse(withUrls, config.url, config)
                assertTrue("${config.url} listing fixture", entries.isNotEmpty())
                assertTrue("${config.url} listing title", entries.all { it.title == FIXTURE_TITLE })
                Triple(FIXTURE_TITLE, entries.first().imageUrl, entries.first().url)
            }

            DiscoveryType.Rss -> {
                val url = syntheticArticleUrl(config, index)
                val imageUrl = "https://cdn.fixture.test/$index.jpg"
                val feed = """
                    <rss version="2.0"><channel>
                      <item><title>$FIXTURE_TITLE</title><link>$url</link>
                        <description>Fixture publisher summary</description>
                        <enclosure url="$imageUrl" type="image/jpeg" />
                      </item>
                    </channel></rss>
                """.trimIndent()
                val entry = FeedParser.parse(feed, config.url).single()
                val filtered = UrlRules.applyWithSource(
                    listOf(entry),
                    config.urlRules,
                    FeedEntry::url
                ).mapNotNull { (feedEntry, url) ->
                    UrlRules.canonicalize(url, config.url)?.let { feedEntry.copy(url = it) }
                }
                assertEquals("${config.url} feed URL rules", 1, filtered.size)
                val accepted = filtered.single()
                Triple(accepted.title, accepted.imageUrl, accepted.url)
            }
        }
    }

    private fun articleFixture(sourceId: String, language: SourceLanguage): String {
        val content = language.extraction.content
        val title = content.titleSelector?.let { selectorNode(it, FIXTURE_TITLE) }
            ?: "<h1>$FIXTURE_TITLE</h1>"
        val paragraphs = "<p>${fixtureSentence(language).repeat(12)}</p>"
        val pruned = content.pruneSelector.orEmpty().split(',')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .joinToString("\n") { selectorNode(it, PRUNE_SENTINEL) }
        val body = selectorNode(content.scopeSelector ?: "article", paragraphs + pruned)
        val image = "https://cdn.fixture.test/$sourceId-${language.language}.jpg"
        return """
            <html><head>
              <link rel="canonical" href="https://fixture.test/$sourceId/story">
              <meta name="description" content="Synthetic article description">
              <meta property="og:image" content="$image">
            </head><body>$title$body</body></html>
        """.trimIndent()
    }

    private fun syntheticArticleUrl(config: DiscoveryConfig, index: Int): String {
        val host = URI(config.url).host
        val regexRule = config.urlRules.firstOrNull { it.type == UrlRuleType.FilterRegex }
        if (regexRule != null) {
            return when {
                host.contains("ada.lk") -> "https://$host/breaking_news/fixture/11-$index"

                host.contains("ft.lk") -> "https://$host/business/fixture-story/1-$index"

                host.contains("virakesari.lk") -> "https://$host/article/${269816 + index}"

                host.contains("newsfirst.lk") -> {
                    val languagePath = when {
                        config.url.contains("/sinhala/") -> "sinhala/"
                        config.url.contains("/tamil/") -> "tamil/"
                        else -> "/"
                    }
                    "${languagePath}2026/12/10/fixture-story-$index"
                }

                host.contains("sundaytimes.lk") ->
                    "https://$host/261204/business/fixture-story-$index.html"

                host.contains("aruna.lk") || host.contains("thamilan.lk") ->
                    "https://$host/articles/fixture$index"

                host.contains("srilankamirror.com") ->
                    "https://$host/2026/12/10/news/fixture-story-$index"

                host.contains("puthiyakural.lk") || host.contains("ceylontoday.lk") ->
                    "https://$host/2026/12/10/fixture-story-$index"

                host.contains("itnnews.lk") ->
                    "https://$host/2026/12/10/${100000 + index}"

                host.contains("tamilmirror.lk") ->
                    "https://$host/news/fixture-story/$index-${100000 + index}"

                host.contains("tamilwin.com") ->
                    "https://$host/article/fixture-story-$index"

                host.contains("examiner.media") ->
                    "https://$host/fixture-story-$index/"

                else -> "https://$host/fixture-story-$index"
            }
        }
        val prefix = config.urlRules.firstOrNull { it.type == UrlRuleType.FilterPrefix }?.value
        return when {
            prefix == null -> "https://$host/fixture-story-$index"

            prefix.startsWith("http") -> "${prefix.trimEnd('/')}/fixture-story-$index"

            else -> "https://$host/${prefix.trimStart('/')}fixture-story-$index"
                .replace("//fixture-story", "/fixture-story")
        }
    }

    private fun syntheticArticleHref(config: DiscoveryConfig, index: Int): String {
        val prefix = config.urlRules.firstOrNull { it.type == UrlRuleType.FilterPrefix }?.value
        return if (prefix?.startsWith('/') == true) {
            "${prefix}fixture-story-$index"
        } else {
            syntheticArticleUrl(config, index)
        }
    }

    private fun selectorNode(
        selector: String,
        content: String,
        leafAttributes: String = ""
    ): String {
        val parts = selector.trim().split(Regex("\\s*>?\\s+")).filter(String::isNotBlank)
        var leaf = true
        return parts.asReversed().fold(content) { child, part ->
            val tag = TAG.find(part)?.value ?: "div"
            val id = ID.find(part)?.groupValues?.get(1)
                ?.let { " id=\"$it\"" }
                .orEmpty()
            val classes = CLASS.findAll(part).map { it.groupValues[1] }.toList()
            val attributes = ATTRIBUTE.findAll(part).map { match ->
                match.groupValues[1] to match.groupValues.getOrNull(2).orEmpty()
            }.toList()
            val classValues = classes + attributes.filter { it.first == "class" }.map { it.second }
            val classAttribute = classValues.takeIf(List<String>::isNotEmpty)
                ?.distinct()
                ?.joinToString(" ")
                ?.let { " class=\"$it\"" }
                .orEmpty()
            val hasExplicitHref = Regex("""\bhref\s*=""").containsMatchIn(leafAttributes)
            val otherAttributes = attributes.filterNot {
                it.first == "class" || (leaf && hasExplicitHref && it.first == "href")
            }
                .joinToString("") { (name, value) -> " $name=\"$value\"" }
            val extra = leafAttributes.takeIf { leaf }.orEmpty()
            leaf = false
            "<$tag$id$classAttribute$otherAttributes$extra>$child</$tag>"
        }
    }

    private fun fixtureSentence(language: SourceLanguage): String = when (language.language) {
        "si" -> "ශ්‍රී ලංකාවේ වාර්තාකරුවන් ජනතාවට ප්‍රයෝජනවත් තොරතුරු සහිත පුවතක් ඉදිරිපත් කරති. "

        "ta" ->
            "இலங்கையின் செய்தியாளர்கள் மக்களுக்கு " +
                "பயனுள்ள தகவல்களுடன் ஒரு செய்தியை வெளியிடுகின்றனர். "

        else -> "The report gives readers useful details about the latest development. "
    }

    private companion object {
        const val FIXTURE_TITLE = "Synthetic fixture headline"
        const val PRUNE_SENTINEL = "PRUNE_FIXTURE_SENTINEL"
        const val MIN_BODY_LENGTH = 200
        val TAG = Regex("^[a-zA-Z][a-zA-Z0-9-]*")
        val ID = Regex("#([a-zA-Z0-9_-]+)")
        val CLASS = Regex("\\.([a-zA-Z0-9_-]+)")
        val ATTRIBUTE =
            Regex("""\[([a-zA-Z0-9_:-]+)(?:\s*(?:[~|^$*]?=)\s*["']?([^"'\]]+)["']?)?\]""")
    }
}
