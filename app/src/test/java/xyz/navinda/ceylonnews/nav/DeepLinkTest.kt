package xyz.navinda.ceylonnews.nav

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun `tab links resolve to their tab`() {
        assertEquals(
            DeepLink.Tab(TopLevelRoute.Search),
            parseDeepLink(android.net.Uri.parse("ceylonnews://search"))
        )
        assertEquals(
            DeepLink.Tab(TopLevelRoute.Saved),
            parseDeepLink(android.net.Uri.parse("ceylonnews://saved"))
        )
        assertEquals(
            DeepLink.Tab(TopLevelRoute.Home),
            parseDeepLink(android.net.Uri.parse("ceylonnews://new-stories"))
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
        assertNull(parseDeepLink(android.net.Uri.parse("ceylonnews://article")))
        assertNull(parseDeepLink(android.net.Uri.parse("https://example.test/article/1")))
    }
}
