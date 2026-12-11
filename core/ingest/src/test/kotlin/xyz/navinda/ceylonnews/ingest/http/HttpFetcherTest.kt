package xyz.navinda.ceylonnews.ingest.http

import java.nio.charset.Charset
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cache
import okhttp3.Headers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpFetcherTest {
    private val server = MockWebServer()
    private val cacheDirectory = Files.createTempDirectory("ingest-http-cache").toFile()
    private val cache = Cache(cacheDirectory, 1024 * 1024L)

    @After
    fun tearDown() {
        cache.close()
        server.close()
        cacheDirectory.deleteRecursively()
    }

    @Test
    fun `request sends the mobile identity and caller validators`() = runTest {
        server.enqueue(MockResponse.Builder().body("feed").build())
        server.start()
        val fetcher = HttpFetcher(
            IngestHttpClient.create(cache, "CeylonNews test"),
            RequestGate(minimumHostSpacingMillis = 0)
        )

        val result = fetcher.get(
            server.url("/feed").toString(),
            mapOf("If-None-Match" to "\"v1\"")
        )

        val request = server.takeRequest()
        assertEquals("CeylonNews test", request.headers["User-Agent"])
        assertEquals("1", request.headers["X-Ceylon-News"])
        assertEquals("\"v1\"", request.headers["If-None-Match"])
        assertEquals("feed", result.body.decodeToString())
    }

    @Test
    fun `conditional not modified response has no body`() = runTest {
        server.enqueue(MockResponse.Builder().code(304).build())
        server.start()
        val fetcher = HttpFetcher(
            IngestHttpClient.create(cache, "CeylonNews test"),
            RequestGate(minimumHostSpacingMillis = 0)
        )

        val result = fetcher.get(server.url("/feed").toString())

        assertTrue(result.notModified)
        assertEquals(0, result.body.size)
    }

    @Test
    fun `oversized responses stop at the configured body limit`() = runTest {
        server.enqueue(MockResponse.Builder().body("123456").build())
        server.start()
        val fetcher = HttpFetcher(
            IngestHttpClient.create(cache, "CeylonNews test"),
            RequestGate(minimumHostSpacingMillis = 0),
            maxResponseBytes = 5
        )

        val failure = runCatching { fetcher.get(server.url("/page").toString()) }.exceptionOrNull()

        assertTrue(failure is ResponseTooLargeException)
    }

    @Test
    fun `temporary server failures retry before returning success`() = runTest {
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(MockResponse.Builder().body("available").build())
        server.start()
        val fetcher = HttpFetcher(
            IngestHttpClient.create(cache, "CeylonNews test"),
            RequestGate(minimumHostSpacingMillis = 0),
            retryDelay = {}
        )

        val result = fetcher.get(server.url("/page").toString())

        assertEquals(200, result.status)
        assertEquals("available", result.body.decodeToString())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `publisher requests follow only same publisher redirects`() = runTest {
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "/story")
                .build()
        )
        server.enqueue(MockResponse.Builder().body("article").build())
        server.start()
        val fetcher = HttpFetcher(
            IngestHttpClient.create(cache, "CeylonNews test"),
            RequestGate(minimumHostSpacingMillis = 0),
            retryDelay = {}
        )

        val result = fetcher.get(
            server.url("/redirect").toString(),
            publisherHost = "localhost"
        )

        assertEquals("article", result.body.decodeToString())
        assertEquals(server.url("/story").toString(), result.url)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `publisher requests reject cross host redirects before following`() = runTest {
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "https://metadata.example/latest")
                .build()
        )
        server.start()
        val fetcher = HttpFetcher(
            IngestHttpClient.create(cache, "CeylonNews test"),
            RequestGate(minimumHostSpacingMillis = 0),
            retryDelay = {}
        )

        val failure = runCatching {
            fetcher.get(server.url("/redirect").toString(), publisherHost = "localhost")
        }.exceptionOrNull()

        assertTrue(failure is PublisherHostException)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `cross origin redirect strips credentials and validators`() = runTest {
        val target = MockWebServer()
        target.enqueue(MockResponse.Builder().body("moved").build())
        target.start()
        try {
            server.enqueue(
                MockResponse.Builder()
                    .code(302)
                    .addHeader("Location", target.url("/page").toString())
                    .build()
            )
            server.start()
            val fetcher = HttpFetcher(
                IngestHttpClient.create(cache, "CeylonNews test"),
                RequestGate(minimumHostSpacingMillis = 0),
                retryDelay = {}
            )

            fetcher.get(
                server.url("/feed").toString(),
                mapOf(
                    "Authorization" to "Bearer secret",
                    "Cookie" to "session=1",
                    "If-None-Match" to "\"v1\"",
                    "X-Trace" to "kept"
                )
            )

            val redirected = checkNotNull(target.takeRequest())
            assertNull(redirected.headers["Authorization"])
            assertNull(redirected.headers["Cookie"])
            assertNull(redirected.headers["If-None-Match"])
            assertEquals("kept", redirected.headers["X-Trace"])
        } finally {
            target.close()
        }
    }

    @Test
    fun `body decoding honors publisher charset`() {
        val latin1 = Charset.forName("ISO-8859-1")
        val result = HttpResult(
            "https://news.example/feed.xml",
            200,
            Headers.Builder().add("Content-Type", "application/xml; charset=ISO-8859-1").build(),
            "café".toByteArray(latin1)
        )

        assertEquals("café", result.bodyText())
    }
}
