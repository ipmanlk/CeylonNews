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
    fun `tab links resolve to their tab`() {
        assertEquals(
            DeepLink.Tab(TopLevelRoute.Search),
            parseDeepLink(android.net.Uri.parse("ceylonnews://search"))
        )
        assertEquals(
            DeepLink.Tab(TopLevelRoute.Saved),
            parseDeepLink(android.net.Uri.parse("ceylonnews://saved"))
        )
    }

    @Test
    fun `anything else resolves to nothing`() {
        assertNull(parseDeepLink(null))
        assertNull(parseDeepLink(android.net.Uri.parse("ceylonnews://article")))
        assertNull(parseDeepLink(android.net.Uri.parse("https://example.test/article/1")))
    }
}
