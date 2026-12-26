package xyz.navinda.ceylonnews.nav

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The deep-link contract: article links carry their id, tab links resolve to
 * their tab, and anything else resolves to nothing (the app opens as normal).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class DeepLinkTest {
    @Test
    fun `article links carry their id`() {
        assertEquals(
            DeepLink.Article("abc123"),
            parseDeepLink(android.net.Uri.parse("ceylonnews://article/abc123"))
        )
    }

    @Test
    fun `article links can resolve a publisher URL`() {
        assertEquals(
            DeepLink.ArticleUrl("https://example.test/story"),
            parseDeepLink(
                android.net.Uri.parse(
                    "ceylonnews://article?url=https%3A%2F%2Fexample.test%2Fstory%3Futm_source%3Dapp"
                )
            )
        )
    }

    @Test
    fun `article links reject non secure publisher URLs`() {
        assertEquals(
            DeepLink.Article("old-id"),
            parseDeepLink(android.net.Uri.parse("ceylonnews://article/old-id?url=http://bad"))
        )
    }

    @Test
    fun `tab links include home and every shortcut address`() {
        assertEquals(
            DeepLink.Tab(TopLevelRoute.Home),
            parseDeepLink(Uri.parse("ceylonnews://home"))
        )
        assertEquals(
            DeepLink.Tab(TopLevelRoute.Search),
            parseDeepLink(Uri.parse("ceylonnews://search"))
        )
        assertEquals(
            DeepLink.Tab(TopLevelRoute.Saved),
            parseDeepLink(Uri.parse("ceylonnews://saved"))
        )
        assertEquals(
            DeepLink.Tab(TopLevelRoute.Home),
            parseDeepLink(Uri.parse("ceylonnews://new-stories"))
        )
    }

    @Test
    fun `uppercase scheme and host still resolve`() {
        assertEquals(
            DeepLink.Tab(TopLevelRoute.Search),
            parseDeepLink(Uri.parse("CEYLONNEWS://SEARCH"))
        )
        assertEquals(
            DeepLink.ArticleUrl("https://example.test/story"),
            parseDeepLink(
                Uri.parse(
                    "ceylonnews://article?url=HTTPS%3A%2F%2FEXAMPLE.TEST%2Fstory"
                )
            )
        )
    }

    @Test
    fun `an article link prefers its secure publisher url over its id`() {
        assertEquals(
            DeepLink.ArticleUrl("https://example.test/story"),
            parseDeepLink(
                Uri.parse(
                    "ceylonnews://article/old-id?url=https%3A%2F%2Fexample.test%2Fstory"
                )
            )
        )
    }

    @Test
    fun `a consumed launch link is not restored again`() {
        val article = android.net.Uri.parse("ceylonnews://article/abc123")

        assertEquals(
            DeepLink.Article("abc123"),
            pendingDeepLinkOnCreate(savedPending = true, launchData = article)
        )
        assertNull(pendingDeepLinkOnCreate(savedPending = false, launchData = article))
        assertEquals(
            DeepLink.Article("abc123"),
            pendingDeepLinkOnCreate(savedPending = null, launchData = article)
        )
    }

    @Test
    fun `anything else resolves to nothing`() {
        assertNull(parseDeepLink(null))
        assertNull(parseDeepLink(Uri.parse("ceylonnews://article")))
        assertNull(parseDeepLink(Uri.parse("https://example.test/article/1")))
        assertNull(parseDeepLink(Uri.parse("ceylonnews://unknown")))
        assertNull(parseDeepLink(Uri.parse("ceylonnews:")))
        assertNull(parseDeepLink(Uri.parse("ceylonnews://")))
    }

    @Test
    fun `unsafe publisher schemes are rejected`() {
        val unsafe = listOf(
            "javascript:alert(1)",
            "file:///etc/passwd",
            "data:text/html,hello",
            "intent://example.test/#Intent;scheme=https;end",
            "mailto:reader@example.test",
            "ftp://example.test/story",
            "//example.test/story",
            "https://user:pass@example.test/story",
            "https://",
            "https://exa mple.test/story"
        )
        unsafe.forEach { raw ->
            val withoutId = parseDeepLink(
                Uri.parse("ceylonnews://article?url=" + Uri.encode(raw))
            )
            assertNull("expected no target for $raw", withoutId)
            val withId = parseDeepLink(
                Uri.parse("ceylonnews://article/fallback?url=" + Uri.encode(raw))
            )
            assertEquals("expected the id fallback for $raw", DeepLink.Article("fallback"), withId)
        }
        assertEquals(
            DeepLink.Article("old-id"),
            parseDeepLink(Uri.parse("ceylonnews://article/old-id?url=http://bad"))
        )
        assertEquals(
            DeepLink.Article("plain"),
            parseDeepLink(
                Uri.parse(
                    "ceylonnews://article/plain?url=" + Uri.encode("http://example.test/plain")
                )
            )
        )
    }

    @Test
    fun `malformed links never crash`() {
        val malformed = listOf(
            "ceylonnews://article/%",
            "ceylonnews://article?url=%",
            "ceylonnews://article?url=" +
                listOf("E0", "A4", "A").joinToString("%", prefix = "%"),
            "ceylonnews://article?url=https%3A%2F%2F",
            "ceylonnews://article?url=",
            "ceylonnews://article//",
            "ceylonnews://article/" + "a".repeat(5_000),
            "ceylonnews://article?url=" + "https%3A%2F%2Fexample.test%2F".repeat(200),
            "ceylonnews://article?url=1&url=2",
            "ceylonnews://article?url=https%3A%2F%2Fexample.test%2Fstory%23part"
        )
        malformed.forEach { raw ->
            val parsed = runCatching { parseDeepLink(Uri.parse(raw)) }.getOrNull()
            if (parsed is DeepLink.ArticleUrl) {
                assertTrue(parsed.url.startsWith("https://"))
                assertFalse(parsed.url.contains('#'))
            }
        }
    }
}
