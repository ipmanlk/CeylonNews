package xyz.navinda.ceylonnews.data.library

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.data.article.ArticleRunnerStub
import xyz.navinda.ceylonnews.data.article.ArticleTestBase

/** Deep links resolve against stored URL keys and fall back to the publisher. */
internal class StoredLinkResolverTest : ArticleTestBase() {
    @Test
    fun `web links resolve to their stored story by url key`() = runBlocking {
        val catalog = loadCatalog()
        storeStory("story", url = "https://ada.example/news/story?utm_source=feed")
        val resolver = StoredLinkResolver(articleService(catalog, ArticleRunnerStub()))

        assertEquals(
            StoredLinkTarget.Story("story"),
            resolver.resolveWebLink("https://ADA.example/news/story/?utm_source=app")
        )
        assertEquals(
            StoredLinkTarget.Story("story"),
            resolver.resolveWebLink("https://ada.example/news/story")
        )
    }

    @Test
    fun `unknown publisher links open in the browser cleaned up`() = runBlocking {
        val catalog = loadCatalog()
        val resolver = StoredLinkResolver(articleService(catalog, ArticleRunnerStub()))

        assertEquals(
            StoredLinkTarget.Browser("https://ada.example/news/missing"),
            resolver.resolveWebLink("https://ADA.example/news/missing?utm_source=app#top")
        )
        assertEquals(
            StoredLinkTarget.Browser("http://ada.example/news/plain"),
            resolver.resolveWebLink("http://ada.example/news/plain")
        )
    }

    @Test
    fun `unsafe and malformed links are refused`() = runBlocking {
        val catalog = loadCatalog()
        val resolver = StoredLinkResolver(articleService(catalog, ArticleRunnerStub()))

        listOf(
            "",
            "   ",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "data:text/html,hello",
            "intent://example.test/#Intent;scheme=https;end",
            "mailto:reader@example.test",
            "ftp://ada.example/story",
            "//ada.example/story",
            "https://user:pass@ada.example/story",
            "https://",
            "https://exa mple.test/story"
        ).forEach { raw ->
            assertNull("expected no target for $raw", resolver.resolveWebLink(raw))
        }
    }
}
