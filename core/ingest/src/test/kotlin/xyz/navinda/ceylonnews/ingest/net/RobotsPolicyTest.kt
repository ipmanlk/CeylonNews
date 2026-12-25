package xyz.navinda.ceylonnews.ingest.net

import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Robots

class RobotsPolicyTest {
    private val servers = mutableListOf<MockWebServer>()

    private fun startServer(dispatcher: Dispatcher): MockWebServer {
        val server = MockWebServer()
        server.dispatcher = dispatcher
        server.useHttps(TestTls.serverSocketFactory)
        server.start()
        servers += server
        return server
    }

    private fun success(body: String, status: Int = 200): FetchResult.Success =
        FetchResult.Success(
            url = "https://localhost/robots.txt",
            status = status,
            headers = Headers.Builder().add("Content-Type", "text/plain").build(),
            body = body.toByteArray(),
            fetchedAt = Instant.EPOCH
        )

    private fun failure(): FetchResult.Failed =
        FetchResult.Failed(FailureKind.NETWORK, detail = "unreachable")

    private fun jsonServer(): MockWebServer = startServer(
        object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"ok\":true}")
                    .build()
        }
    )

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.close() } }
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
    fun `4xx means no restrictions and the empty copy is cached`() = runBlocking {
        val clock = MutableClock()
        val store = InMemoryRobotsStore()
        val policy = RobotsPolicy(store = store, clock = clock)
        var downloads = 0
        val download = RobotsDownloader {
            downloads++
            success("", status = 404)
        }

        val first = policy.decision("https://localhost/api", ignored = false, download = download)
        val second = policy.decision("https://localhost/news", ignored = false, download = download)

        assertTrue(first.allowed)
        assertTrue(second.allowed)
        assertEquals(1, downloads)
        assertEquals("", store.read("localhost")?.body)
    }

    @Test
    fun `ignored robots skips download and allows every address`() = runBlocking {
        val clock = MutableClock()
        val store = InMemoryRobotsStore().apply {
            write(
                "localhost",
                RobotsRecord(
                    body = "User-agent: *\nDisallow: /api\n",
                    fetchedAt = clock.instant()
                )
            )
        }
        val policy = RobotsPolicy(store = store, clock = clock)
        var downloads = 0

        val decision = policy.decision(
            "https://localhost/api",
            ignored = true,
            download = {
                downloads++
                failure()
            }
        )

        assertTrue(decision.allowed)
        assertEquals(0, downloads)
    }

    @Test
    fun `cache lasts 24 hours and then refreshes`() = runBlocking {
        val clock = MutableClock(0L)
        val store = InMemoryRobotsStore()
        val policy = RobotsPolicy(store = store, clock = clock)
        var downloads = 0
        var body = "User-agent: *\nDisallow: /old\n"
        val download = RobotsDownloader {
            downloads++
            success(body)
        }

        assertFalse(policy.decision("https://localhost/old", false, download).allowed)
        clock.advance(23L * 60 * 60 * 1_000)
        assertFalse(policy.decision("https://localhost/old", false, download).allowed)
        assertEquals(1, downloads)

        clock.advance(2L * 60 * 60 * 1_000)
        body = "User-agent: *\nAllow: /\n"
        val refreshed = policy.decision("https://localhost/old", false, download)
        assertTrue(refreshed.allowed)
        assertEquals(2, downloads)
    }

    @Test
    fun `unreachable host uses a stale copy and disallows after seven days`() = runBlocking {
        val clock = MutableClock(0L)
        val store = InMemoryRobotsStore()
        val policy = RobotsPolicy(store = store, clock = clock)
        var downloads = 0
        var reachable = true
        val download = RobotsDownloader {
            downloads++
            if (reachable) success("User-agent: *\nDisallow: /blocked\n") else failure()
        }

        assertTrue(policy.decision("https://localhost/news", false, download).allowed)
        assertEquals(1, downloads)

        clock.advance(25L * 60 * 60 * 1_000)
        reachable = false
        val firstStale = policy.decision("https://localhost/news", false, download)
        assertTrue(firstStale.allowed)
        assertEquals(2, downloads)
        assertNotNull(firstStale.retryAt)
        val retryAt = firstStale.retryAt

        clock.advance(10L * 60 * 1_000)
        val stillStale = policy.decision("https://localhost/news", false, download)
        assertTrue(stillStale.allowed)
        assertEquals(2, downloads)
        assertEquals(retryAt, stillStale.retryAt)
        assertFalse(policy.decision("https://localhost/blocked", false, download).allowed)

        clock.advance(6L * 60 * 1_000)
        val retried = policy.decision("https://localhost/news", false, download)
        assertTrue(retried.allowed)
        assertEquals(3, downloads)

        clock.nowMillis = 7L * 24 * 60 * 60 * 1_000 + 1
        clock.advance(30L * 60 * 1_000)
        val expired = policy.decision("https://localhost/news", false, download)
        assertFalse(expired.allowed)
        assertNotNull(expired.retryAt)
    }

    @Test
    fun `unreachable host without a copy disallows and backs off`() = runBlocking {
        val clock = MutableClock(0L)
        val store = InMemoryRobotsStore()
        val policy = RobotsPolicy(store = store, clock = clock)
        var downloads = 0
        val download = RobotsDownloader {
            downloads++
            failure()
        }

        val first = policy.decision("https://localhost/news", false, download)
        assertFalse(first.allowed)
        assertNotNull(first.retryAt)
        val retryAt = first.retryAt

        clock.advance(1_000L)
        val second = policy.decision("https://localhost/news", false, download)
        assertFalse(second.allowed)
        assertEquals(retryAt, second.retryAt)
        assertEquals(1, downloads)
    }

    @Test
    fun `fetcher checks cached robots for JSON addresses`() = runBlocking {
        val server = jsonServer()
        val clock = MutableClock()
        val store = InMemoryRobotsStore().apply {
            write(
                "localhost",
                RobotsRecord(
                    body = "User-agent: *\nDisallow: /api\n",
                    fetchedAt = clock.instant()
                )
            )
        }
        val wait = RecordingWait(clock)
        val fetcher = HttpFetcher(
            baseClient = trustedClient(),
            clock = clock,
            wait = { wait.wait(it) },
            robotsPolicy = RobotsPolicy(store = store, clock = clock)
        )

        val blocked = fetcher.fetch(
            "source",
            testSite(),
            Fetch(url = server.url("/api/list").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON,
            FetchResource.LIST
        )
        assertTrue(blocked is FetchResult.Failed)
        assertEquals(FailureKind.ROBOTS, (blocked as FetchResult.Failed).kind)
        assertEquals(0, server.requestCount)

        val ignored = fetcher.fetch(
            "source",
            testSite(robots = Robots(ignore = true)),
            Fetch(url = server.url("/api/list").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON,
            FetchResource.LIST
        )
        assertTrue(ignored is FetchResult.Success)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `robots is checked on every redirect address`() = runBlocking {
        val second = jsonServer()
        val first = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.url.encodedPath == "/old") {
                        MockResponse.Builder()
                            .code(302)
                            .addHeader(
                                "Location",
                                "https://second.example:${second.port}/moved"
                            )
                            .build()
                    } else {
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "application/json")
                            .body("{\"ok\":true}")
                            .build()
                    }
            }
        )
        val clock = MutableClock()
        val store = InMemoryRobotsStore().apply {
            write("localhost", RobotsRecord(body = "", fetchedAt = clock.instant()))
            write(
                "second.example",
                RobotsRecord(
                    body = "User-agent: *\nDisallow: /moved\n",
                    fetchedAt = clock.instant()
                )
            )
        }
        val wait = RecordingWait(clock)
        val fetcher = HttpFetcher(
            baseClient = trustedClient(),
            clock = clock,
            wait = { wait.wait(it) },
            robotsPolicy = RobotsPolicy(store = store, clock = clock)
        )

        val result = fetcher.fetch(
            "source",
            testSite(domains = listOf("localhost", "second.example")),
            Fetch(url = first.url("/old").toString()),
            Lane.TAP,
            RunBudget.unlimited()
        )

        assertTrue(result is FetchResult.Failed)
        assertEquals(FailureKind.ROBOTS, (result as FetchResult.Failed).kind)
        assertEquals(1, first.requestCount)
        assertEquals(0, second.requestCount)
    }
}
