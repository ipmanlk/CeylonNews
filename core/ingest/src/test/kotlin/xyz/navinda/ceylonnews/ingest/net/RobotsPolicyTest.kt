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
import org.junit.Assert.assertNull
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

        assertEquals(clock.instant().plusSeconds(30), retryAt)
        clock.advance(10_000L)
        val stillStale = policy.decision("https://localhost/news", false, download)
        assertTrue(stillStale.allowed)
        assertEquals(2, downloads)
        assertEquals(retryAt, stillStale.retryAt)
        assertFalse(policy.decision("https://localhost/blocked", false, download).allowed)

        clock.advance(21_000L)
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

    @Test
    fun `local robots failures do not start backoff and keep their kind`() = runBlocking {
        val kinds = listOf(FailureKind.OFFLINE, FailureKind.TOO_LARGE, FailureKind.RATE_LIMITED)
        kinds.forEach { kind ->
            val clock = MutableClock(0L)
            val store = InMemoryRobotsStore()
            val policy = RobotsPolicy(store = store, clock = clock)
            var downloads = 0
            val failed = FetchResult.Failed(
                kind,
                retryAt = if (kind == FailureKind.RATE_LIMITED) {
                    clock.instant().plusSeconds(60)
                } else {
                    null
                },
                detail = "local"
            )
            val download = RobotsDownloader {
                downloads++
                failed
            }
            val first = policy.decision("https://localhost/news", false, download)
            assertFalse(first.allowed)
            assertEquals(kind, first.failure?.kind)
            assertNull(store.read("localhost")?.failingSince)
            clock.advance(1_000L)
            policy.decision("https://localhost/news", false, download)
            assertEquals("$kind should not back off", 2, downloads)
        }
    }

    @Test
    fun `network robots failures back off from thirty seconds`() = runBlocking {
        listOf(FailureKind.NETWORK, FailureKind.TIMEOUT).forEach { kind ->
            val clock = MutableClock(0L)
            val store = InMemoryRobotsStore()
            val policy = RobotsPolicy(store = store, clock = clock)
            var downloads = 0
            val download = RobotsDownloader {
                downloads++
                FetchResult.Failed(kind, detail = "down")
            }
            val first = policy.decision("https://localhost/news", false, download)
            assertFalse(first.allowed)
            assertEquals(kind, first.failure?.kind)
            assertEquals(clock.instant().plusSeconds(30), first.retryAt)
            clock.advance(29_000L)
            policy.decision("https://localhost/news", false, download)
            assertEquals(1, downloads)
            clock.advance(1_001L)
            policy.decision("https://localhost/news", false, download)
            assertEquals(2, downloads)
        }
    }

    @Test
    fun `server errors in robots keep the long backoff`() = runBlocking {
        val clock = MutableClock(0L)
        val store = InMemoryRobotsStore()
        val policy = RobotsPolicy(store = store, clock = clock)
        var downloads = 0
        val download = RobotsDownloader {
            downloads++
            success("", status = 503)
        }
        val first = policy.decision("https://localhost/news", false, download)
        assertFalse(first.allowed)
        assertNull(first.failure)
        assertEquals(clock.instant().plusMillis(15L * 60 * 1_000), first.retryAt)
        clock.advance(60_000L)
        policy.decision("https://localhost/news", false, download)
        assertEquals(1, downloads)
        clock.advance(14L * 60 * 1_000)
        policy.decision("https://localhost/news", false, download)
        assertEquals(2, downloads)
    }

    @Test
    fun `fetcher never fetches a page while robots is unknown except with stale copy`() =
        runBlocking {
            val pagePaths = mutableListOf<String>()
            val server = startServer(
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when (request.url.encodedPath) {
                            "/robots.txt" -> MockResponse.Builder()
                                .code(500)
                                .body("boom")
                                .build()

                            else -> {
                                pagePaths += request.url.encodedPath
                                MockResponse.Builder()
                                    .code(200)
                                    .addHeader("Content-Type", "application/json")
                                    .body("{\"ok\":true}")
                                    .build()
                            }
                        }
                }
            )
            val clock = MutableClock()
            val wait = RecordingWait(clock)
            val site = testSite()
            val fetcher = HttpFetcher(
                baseClient = trustedClient(),
                clock = clock,
                wait = { wait.wait(it) },
                robotsPolicy = RobotsPolicy(store = InMemoryRobotsStore(), clock = clock)
            )

            val blocked = fetcher.fetch(
                "source",
                site,
                Fetch(url = server.url("/page").toString()),
                Lane.TAP,
                RunBudget.unlimited(),
                ExpectedContent.JSON
            )

            assertTrue(blocked is FetchResult.Failed)
            assertEquals(FailureKind.ROBOTS, (blocked as FetchResult.Failed).kind)
            assertTrue(pagePaths.isEmpty())

            val staleStore = InMemoryRobotsStore().apply {
                write(
                    "localhost",
                    RobotsRecord(
                        body = "User-agent: *\nAllow: /\n",
                        fetchedAt = clock.instant().minusSeconds(25L * 60 * 60)
                    )
                )
            }
            val staleFetcher = HttpFetcher(
                baseClient = trustedClient(),
                clock = clock,
                wait = { wait.wait(it) },
                robotsPolicy = RobotsPolicy(store = staleStore, clock = clock)
            )
            val allowed = staleFetcher.fetch(
                "source",
                site,
                Fetch(url = server.url("/stale-page").toString()),
                Lane.TAP,
                RunBudget.unlimited(),
                ExpectedContent.JSON
            )

            assertTrue(allowed is FetchResult.Success)
            assertEquals(listOf("/stale-page"), pagePaths)
        }
}
