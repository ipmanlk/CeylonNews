package xyz.navinda.ceylonnews.ingest.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.ThumbnailListingConfig

class ListingImagesTest {
    private val pageUrl = "https://news.example/latest"

    @Test
    fun `listing cards fill lazy images by article identity`() {
        val html = """
            <div class="card">
              <a href="/news/rain"><img src="data:image/svg+xml;base64,AA" data-src="/img/rain.jpg"></a>
              <h2><a href="/news/rain">Rain alert</a></h2>
            </div>
            <div class="card">
              <a href="/sport/match"><img data-src="/img/match.jpg"></a>
              <h2><a href="/sport/match">Match result</a></h2>
            </div>
        """.trimIndent()

        val images = ListingImages.parse(
            html,
            pageUrl,
            ThumbnailListingConfig(
                url = pageUrl,
                linkSelector = "div.card a"
            )
        )

        assertEquals(
            "https://news.example/img/rain.jpg",
            images[ListingImages.imageIdentity("https://news.example/news/rain")]
        )
        assertEquals(
            "https://news.example/img/match.jpg",
            images[ListingImages.imageIdentity("https://news.example/sport/match")]
        )
    }

    @Test
    fun `wanted article key finds its card image beside a category link`() {
        val html = """
            <div class="card">
              <a href="/category/news"><img data-src="/img/card.jpg"></a>
              <h2><a href="/news/rain">Rain alert</a></h2>
            </div>
        """.trimIndent()
        val wanted = listOfNotNull(
            ListingImages.imageIdentity("https://news.example/news/rain")
        ).toSet()

        val images = ListingImages.parse(
            html,
            pageUrl,
            ThumbnailListingConfig(url = pageUrl, linkSelector = "div.card"),
            wantedKeys = wanted
        )

        assertEquals(
            "https://news.example/img/card.jpg",
            images[ListingImages.imageIdentity("https://news.example/news/rain")]
        )
        assertTrue(images.keys.none { it.endsWith("/category/news") })
    }

    @Test
    fun `identity ignores scheme query and www so a feed link matches its card`() {
        val key = ListingImages.imageIdentity("https://www.news.example/news/rain/?utm_source=rss")
        assertEquals("news.example/news/rain", key)
        assertEquals(key, ListingImages.imageIdentity("http://news.example/news/rain"))
        assertNull(ListingImages.imageIdentity("data:image/png;base64,AA"))
    }

    @Test
    fun `listing skips logos ads and images shared by a list container`() {
        val html = """
            <header><a href="/news/rain"><img src="/logo.png" alt="site logo"></a></header>
            <div class="card"><a href="/news/rain"><img data-src="/img/rain.jpg"></a></div>
            <ul>
              <li><a href="/news/one">One</a></li>
              <li><a href="/news/two">Two</a></li>
              <li><img src="/img/two.jpg"></li>
            </ul>
        """.trimIndent()

        val images = ListingImages.parse(
            html,
            pageUrl,
            ThumbnailListingConfig(url = pageUrl)
        )

        assertEquals(
            "https://news.example/img/rain.jpg",
            images[ListingImages.imageIdentity("https://news.example/news/rain")]
        )
        assertTrue(images.keys.none { it.endsWith("/news/two") })
    }

    @Test
    fun `next image cards unwrap the publisher image behind the proxy`() {
        val html = """
            <div class="card">
              <a href="/news/rain">
                <img srcset="/_next/image?url=https%3A%2F%2Fmedia.example%2Frain.jpg&amp;w=360&amp;q=60 360w,
                             /_next/image?url=https%3A%2F%2Fmedia.example%2Frain.jpg&amp;w=1280&amp;q=60 1280w">
              </a>
            </div>
        """.trimIndent()

        val images = ListingImages.parse(
            html,
            pageUrl,
            ThumbnailListingConfig(url = pageUrl, linkSelector = "div.card a")
        )

        assertEquals(
            "https://media.example/rain.jpg",
            images[ListingImages.imageIdentity("https://news.example/news/rain")]
        )
    }

    @Test
    fun `plain http card images are upgraded for a secure listing`() {
        val html = "<a href='/story'><img src='http://news.example/img/a.jpg'></a>"

        val images = ListingImages.parse(
            html,
            pageUrl,
            ThumbnailListingConfig(url = pageUrl, linkSelector = "a")
        )

        assertEquals(
            "https://news.example/img/a.jpg",
            images[ListingImages.imageIdentity("https://news.example/story")]
        )
    }
}
