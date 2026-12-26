package xyz.navinda.ceylonnews.platform.browser

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.OkHttp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDecision
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceRequest
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceType
import xyz.navinda.ceylonnews.ingest.recipe.Browser

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RenderPagePolicyTest {
    @Before
    fun initializeOkHttp() {
        OkHttp.initialize(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun `only http and https page addresses are accepted`() {
        assertTrue(isAllowedPageAddress("https://news.lk/story"))
        assertTrue(isAllowedPageAddress("http://news.lk/story"))
        assertFalse(isAllowedPageAddress("file:///tmp/page.html"))
        assertFalse(isAllowedPageAddress("content://com.example/page"))
        assertFalse(isAllowedPageAddress("intent://news.lk/#Intent;scheme=https;end"))
        assertFalse(isAllowedPageAddress("javascript:alert(1)"))
        assertFalse(isAllowedPageAddress("data:text/html,hello"))
        assertFalse(isAllowedPageAddress("news-app://open"))
        assertFalse(isAllowedPageAddress(""))
    }

    @Test
    fun `publisher host is lowercased without a trailing dot`() {
        assertEquals("news.lk", renderPublisherHost("https://NEWS.LK./story"))
        assertEquals("news.lk", renderPublisherHost("http://news.lk:8080/story"))
        assertNull(renderPublisherHost("file:///tmp/page.html"))
        assertNull(renderPublisherHost("not an address"))
    }

    @Test
    fun `packaged and bundle ad hosts are both blocked`() {
        val policy = renderResourcePolicy(
            "https://news.lk/story",
            Browser(images = true),
            setOf("ADS.Example.", "tracker.example")
        )
        assertNotNull(policy)
        val rendered = policy ?: return

        assertBlocked(rendered, "https://taboola.com/widget.js", ResourceType.Script)
        assertBlocked(rendered, "https://ads.example/banner.js", ResourceType.Script)
        assertBlocked(rendered, "https://cdn.ads.example/banner.js", ResourceType.Script)
        assertBlocked(rendered, "https://tracker.example/pixel.js", ResourceType.Script)
        val image = rendered.decide(
            ResourceRequest(
                "https://taboola.com/banner.png",
                ResourceType.Image
            )
        )
        assertTrue(image is ResourceDecision.Placeholder)
    }

    @Test
    fun `allow lists add script and data hosts without opening other third parties`() {
        val policy = renderResourcePolicy(
            "https://news.lk/story",
            Browser(
                allowScripts = listOf("CDN.Example."),
                allowXhr = listOf("api.example")
            ),
            emptySet()
        )
        assertNotNull(policy)
        val rendered = policy ?: return

        assertEquals(
            ResourceDecision.Allow,
            rendered.decide(
                ResourceRequest("https://cdn.example/app.js", ResourceType.Script)
            )
        )
        assertEquals(
            ResourceDecision.Block,
            rendered.decide(
                ResourceRequest("https://other.example/app.js", ResourceType.Script)
            )
        )
        assertEquals(
            ResourceDecision.Allow,
            rendered.decide(
                ResourceRequest("https://api.example/data", ResourceType.Xhr)
            )
        )
        assertEquals(
            ResourceDecision.Block,
            rendered.decide(
                ResourceRequest("https://other.example/data", ResourceType.Xhr)
            )
        )
    }

    @Test
    fun `images follow the recipe setting and first party resources stay allowed`() {
        val withoutImages = renderResourcePolicy(
            "https://news.lk/story",
            Browser(images = false),
            emptySet()
        )
        assertNotNull(withoutImages)
        val noImages = withoutImages ?: return
        assertTrue(
            noImages.decide(
                ResourceRequest("https://news.lk/photo.png", ResourceType.Image)
            ) is ResourceDecision.Placeholder
        )
        assertEquals(
            ResourceDecision.Allow,
            noImages.decide(ResourceRequest("https://news.lk/app.js", ResourceType.Script))
        )

        val withImages = renderResourcePolicy(
            "https://news.lk/story",
            Browser(images = true),
            emptySet()
        )
        assertNotNull(withImages)
        assertEquals(
            ResourceDecision.Allow,
            withImages?.decide(
                ResourceRequest("https://news.lk/photo.png", ResourceType.Image)
            )
        )
    }

    @Test
    fun `unsupported page addresses yield no policy`() {
        assertNull(renderResourcePolicy("file:///tmp/page.html", Browser(), emptySet()))
        assertNull(renderResourcePolicy("content://page", Browser(), emptySet()))
        assertNull(renderResourcePolicy("intent://page", Browser(), emptySet()))
    }

    private fun assertBlocked(
        policy: xyz.navinda.ceylonnews.ingest.net.policy.ResourcePolicy,
        url: String,
        type: ResourceType
    ) {
        assertEquals(
            ResourceDecision.Block,
            policy.decide(ResourceRequest(url, type))
        )
    }
}
