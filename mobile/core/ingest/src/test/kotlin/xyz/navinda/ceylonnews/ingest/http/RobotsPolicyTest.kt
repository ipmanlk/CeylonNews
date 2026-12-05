package xyz.navinda.ceylonnews.ingest.http

import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RobotsPolicyTest {
    private val server = MockWebServer()
    private val cacheDirectory = Files.createTempDirectory("robots-http-cache").toFile()
    private val diskCache = Cache(cacheDirectory, 1024 * 1024L)

    @After
    fun tearDown() {
        diskCache.close()
        server.close()
        cacheDirectory.deleteRecursively()
    }

    @Test
    fun `specific crawler group and longest allow rule win`() {
        val rules = RobotsRules.parse(
            """
                User-agent: *
                Disallow: /private

                User-agent: CeylonNews
                Disallow: /private
                Allow: /private/public
                Disallow: /*.pdf$
                Crawl-delay: 1.5
            """.trimIndent(),
            "CeylonNews/11.0"
        )

        assertFalse(rules.allows("/private/draft"))
        assertTrue(rules.allows("/private/public/article"))
        assertFalse(rules.allows("/files/report.pdf"))
        assertTrue(rules.allows("/files/report.pdf.html"))
        assertEquals(1_500L, rules.crawlDelayMillis)
    }

    @Test
    fun `matching rules are fetched once and cached per origin`() = runTest {
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .body("User-agent: *\nDisallow: /blocked\n")
                .build()
        )
        val fetcher = HttpFetcher(
            OkHttpClient.Builder().cache(diskCache).build(),
            RequestGate(minimumHostSpacingMillis = 0),
            retryDelay = {}
        )
        val robots = RobotsCache(fetcher, "CeylonNews/11.0")
        val first = robots.evaluate(server.url("/blocked/article").toString())
        val second = robots.evaluate(server.url("/news/article").toString())

        assertFalse(first.allowed)
        assertTrue(second.allowed)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `ignore robots skips policy fetch`() = runTest {
        server.start()
        val robots = RobotsCache(
            HttpFetcher(OkHttpClient(), RequestGate(minimumHostSpacingMillis = 0)),
            "CeylonNews/11.0"
        )

        val decision = robots.evaluate(server.url("/blocked").toString(), ignored = true)

        assertTrue(decision.allowed)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `robots redirects stay on the publisher domain`() = runTest {
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "http://169.254.169.254/latest")
                .build()
        )
        val fetcher = HttpFetcher(
            OkHttpClient(),
            RequestGate(minimumHostSpacingMillis = 0),
            retryDelay = {}
        )
        val robots = RobotsCache(fetcher, "CeylonNews/11.0")

        val decision = robots.evaluate(server.url("/news").toString())

        assertTrue(decision.allowed)
        assertEquals(1, server.requestCount)
    }
}
