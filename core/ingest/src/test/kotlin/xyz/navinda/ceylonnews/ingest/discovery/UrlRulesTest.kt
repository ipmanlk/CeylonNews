package xyz.navinda.ceylonnews.ingest.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.PrependCondition
import xyz.navinda.ceylonnews.ingest.config.UrlRule
import xyz.navinda.ceylonnews.ingest.config.UrlRuleType

class UrlRulesTest {
    @Test
    fun `filters run before transforms and duplicate rules retain input order`() {
        val rules = listOf(
            UrlRule(UrlRuleType.Prepend, value = "https://news.example"),
            UrlRule(UrlRuleType.FilterPrefix, value = "/news/")
        )

        assertEquals(
            listOf("https://news.example/news/a"),
            UrlRules.apply(listOf("/news/a", "/sport/b"), rules)
        )
    }

    @Test
    fun `prepend conditions and normalization follow source rules`() {
        val rules = listOf(
            UrlRule(
                UrlRuleType.Prepend,
                value = "https:",
                condition = PrependCondition.IfProtocolRelative
            ),
            UrlRule(UrlRuleType.Normalize)
        )

        assertEquals(
            listOf("https://example.com/article", "http://example.com/news"),
            UrlRules.apply(listOf("//example.com/article/", "HTTP://example.com/news"), rules)
        )
    }

    @Test
    fun `canonical URL removes click tracking and fragment while preserving query values`() {
        assertEquals(
            "https://news.example/article?id=one+two",
            UrlRules.canonicalize(
                "HTTPS://NEWS.EXAMPLE/article?id=one+two&utm_source=feed&fbclid=click#section"
            )
        )
    }

    @Test
    fun `canonical URL drops feed traffic source`() {
        assertEquals(
            "https://news.example/article",
            UrlRules.canonicalize("https://news.example/article?traffic_source=rss")
        )
    }

    @Test
    fun `canonical URL resolves relative links and rejects unsafe targets`() {
        assertEquals(
            "https://news.example/story/a",
            UrlRules.canonicalize("../story/a#top", "https://news.example/latest/list")
        )
        assertNull(UrlRules.canonicalize("javascript:alert(1)", "https://news.example"))
        assertNull(UrlRules.canonicalize("https://user@news.example/story"))
    }

    @Test
    fun `invalid regex rule leaves candidate URLs untouched`() {
        assertEquals(
            listOf("/story/a"),
            UrlRules.apply(
                listOf("/story/a"),
                listOf(UrlRule(UrlRuleType.FilterRegex, value = "["))
            )
        )
    }
}
