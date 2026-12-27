package xyz.navinda.ceylonnews.ingest.engine.list

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.LinkOp
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Replacement
import xyz.navinda.ceylonnews.ingest.recipe.Site

class LinkRulesTest {
    private val site = Site(domains = listOf("news.example"))
    private val base = "https://news.example/latest/list".toHttpUrl()

    private fun absolute(raw: String): String? = LinkRules.absolute(raw, base, site)?.toString()

    private fun apply(raw: String, vararg links: LinkOp): String? =
        LinkRules.apply(raw.toHttpUrl(), site, links.toList())?.toString()

    @Test
    fun `a relative link joins the address of the list`() {
        assertEquals("https://news.example/story/a", absolute("../story/a"))
        assertEquals("https://news.example/story/b", absolute(" /story/b "))
    }

    @Test
    fun `a link that is not a web address is refused`() {
        listOf(
            "",
            "javascript:alert(1)",
            "data:text/html,hello",
            "mailto:desk@news.example",
            "file:///etc/hosts",
            "intent://story#Intent;end"
        ).forEach { raw -> assertNull(raw, absolute(raw)) }
    }

    @Test
    fun `a link to another host is refused`() {
        listOf(
            "https://other.example/story",
            "//other.example/story",
            "https://news.example.other.example/story",
            "https://fakenews.example/story",
            "http://127.0.0.1/story",
            "http://localhost/story"
        ).forEach { raw -> assertNull(raw, absolute(raw)) }
    }

    @Test
    fun `a link with sign-in details is refused`() {
        assertNull(absolute("https://user@news.example/story"))
        assertNull(absolute("https://user:secret@news.example/story"))
        assertNull(absolute("https://news.example@other.example/story"))
    }

    @Test
    fun `tracking goes while other query values stay`() {
        assertEquals(
            "https://news.example/story?id=7&page=2",
            apply("https://news.example/story?utm_source=x&id=7&FBCLID=y&gclid=z&page=2")
        )
    }

    @Test
    fun `steps run in written order`() {
        val toStory = LinkOp(replace = listOf(Replacement(RecipePattern("/amp/"), "/story/")))
        val keepStories = LinkOp(keep = RecipePattern("/story/"))

        assertEquals(
            "https://news.example/story/1",
            apply("https://news.example/amp/1", toStory, keepStories)
        )
        assertNull(apply("https://news.example/amp/1", keepStories, toStory))
    }

    @Test
    fun `a replacement cannot leave the publisher or the web`() {
        listOf("https://other.example/", "https://user@news.example/", "ftp://news.example/", "x")
            .forEach { target ->
                val away = LinkOp(
                    replace = listOf(Replacement(RecipePattern("^https://news\\.example/"), target))
                )
                assertNull(target, apply("https://news.example/story", away))
            }
    }

    @Test
    fun `the url key ignores scheme www fragment and final slash`() {
        assertEquals(
            LinkRules.urlKey("https://www.news.example/story/1/#top".toHttpUrl()),
            LinkRules.urlKey("http://news.example/story/1".toHttpUrl())
        )
    }
}
