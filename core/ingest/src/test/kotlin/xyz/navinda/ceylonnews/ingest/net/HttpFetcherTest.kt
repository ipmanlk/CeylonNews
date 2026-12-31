package xyz.navinda.ceylonnews.ingest.net

import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.FetchBody
import xyz.navinda.ceylonnews.ingest.recipe.HeaderValues
import xyz.navinda.ceylonnews.ingest.recipe.HttpMethod
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Robots

class HttpFetcherTest {
    private val servers = mutableListOf<MockWebServer>()

    private fun startServer(dispatcher: Dispatcher? = null): MockWebServer {
        val server = MockWebServer()
        if (dispatcher != null) server.dispatcher = dispatcher
        server.useHttps(TestTls.serverSocketFactory)
        server.start()
        servers += server
        return server
    }

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.close() } }
    }

    private fun jsonResponse(body: String = "{\"ok\":true}"): MockResponse =
        MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "application/json; charset=utf-8")
            .body(body)
            .build()

    @Test
    fun `GET merges source and request headers and drops null and blocked headers`() = runBlocking {
        val server = startServer()
        server.enqueue(jsonResponse())
        val fetcher = testFetcher()
        val site = testSite(
            headers = HeaderValues(
                mapOf(
                    "X-Site" to "site",
                    "Accept" to "application/json",
                    "X-Removed" to "gone"
                )
            )
        )
        val request = Fetch(
            url = server.url("/feed").toString(),
            headers = HeaderValues(
                mapOf(
                    "X-Request" to "request",
                    "Accept" to "overridden",
                    "User-Agent" to null,
                    "X-Ceylon-News" to null,
                    "X-Removed" to null,
                    "Host" to "evil.example",
                    "Authorization" to "Bearer secret",
                    "Connection" to "upgrade"
                )
            )
        )

        val result = fetcher.fetch(
            "source",
            site,
            request,
            Lane.REFRESH,
            RunBudget.unlimited(),
            ExpectedContent.JSON,
            FetchResource.LIST
        )

        assertTrue(result is FetchResult.Success)
        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("site", recorded.headers["X-Site"])
        assertEquals("request", recorded.headers["X-Request"])
        assertEquals("overridden", recorded.headers["Accept"])
        assertNull(recorded.headers["User-Agent"])
        assertNull(recorded.headers["X-Ceylon-News"])
        assertNull(recorded.headers["X-Removed"])
        assertNull(recorded.headers["Authorization"])
        assertEquals("localhost", recorded.url.host)
        assertNotEquals("evil.example", recorded.headers["Host"])
        assertNotEquals("upgrade", recorded.headers["Connection"])
    }

    @Test
    fun `POST sends form, JSON and text bodies with their content types`() = runBlocking {
        val server = startServer(JsonDispatcher())
        val fetcher = testFetcher()
        val site = testSite(robots = Robots(ignore = true))

        val form = Fetch(
            url = server.url("/form").toString(),
            method = HttpMethod.POST,
            body = FetchBody.Form(mapOf("name" to "a b&c", "si" to "සිං"))
        )
        val json = Fetch(
            url = server.url("/json").toString(),
            method = HttpMethod.POST,
            body = FetchBody.Json(
                buildJsonObject {
                    put("title", "hello")
                    put("count", 3)
                }
            )
        )
        val text = Fetch(
            url = server.url("/text").toString(),
            method = HttpMethod.POST,
            body = FetchBody.Text("plain body")
        )

        listOf(form, json, text).forEach { request ->
            val result = fetcher.fetch(
                "source",
                site,
                request,
                Lane.REFRESH,
                RunBudget.unlimited()
            )
            assertTrue(result is FetchResult.Success)
        }

        val formRequest = server.takeRequest()
        assertEquals("POST", formRequest.method)
        val formBody = checkNotNull(formRequest.body).utf8()
        assertEquals("name=a+b%26c&si=%E0%B7%83%E0%B7%92%E0%B6%82", formBody)
        assertTrue(
            formRequest.headers["Content-Type"].orEmpty()
                .startsWith("application/x-www-form-urlencoded")
        )

        val jsonRequest = server.takeRequest()
        assertEquals("POST", jsonRequest.method)
        assertEquals("{\"title\":\"hello\",\"count\":3}", checkNotNull(jsonRequest.body).utf8())
        assertTrue(jsonRequest.headers["Content-Type"].orEmpty().startsWith("application/json"))

        val textRequest = server.takeRequest()
        assertEquals("POST", textRequest.method)
        assertEquals("plain body", checkNotNull(textRequest.body).utf8())
        assertTrue(textRequest.headers["Content-Type"].orEmpty().startsWith("text/plain"))
    }

    @Test
    fun `query parameters are encoded and added to the URL`() = runBlocking {
        val server = startServer()
        server.enqueue(jsonResponse())
        val fetcher = testFetcher()
        val request = Fetch(
            url = server.url("/search").toString(),
            query = mapOf<String, JsonElement>(
                "q" to JsonPrimitive("news & views"),
                "empty" to JsonNull,
                "nested" to buildJsonObject { put("a", 1) }
            )
        )

        val result = fetcher.fetch(
            "source",
            testSite(),
            request,
            Lane.REFRESH,
            RunBudget.unlimited()
        )

        assertTrue(result is FetchResult.Success)
        val recorded = server.takeRequest()
        val url = recorded.url
        assertEquals("news & views", url.queryParameter("q"))
        assertEquals("{\"a\":1}", url.queryParameter("nested"))
        assertEquals("", url.queryParameter("empty"))
        assertFalse(recorded.target.contains("news & views"))
    }

    @Test
    fun `redirect to another domain fails with OTHER_DOMAIN`() = runBlocking {
        val server = startServer()
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "https://evil.example/story")
                .build()
        )
        val fetcher = testFetcher()

        val result = fetcher.fetch(
            "source",
            testSite(),
            Fetch(url = server.url("/old").toString()),
            Lane.TAP,
            RunBudget.unlimited()
        )

        assertTrue(result is FetchResult.Failed)
        assertEquals(FailureKind.OTHER_DOMAIN, (result as FetchResult.Failed).kind)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `publisher redirects follow and plain links upgrade to HTTPS`() = runBlocking {
        val server = startServer()
        val port = server.port
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "http://localhost:$port/story")
                .build()
        )
        server.enqueue(jsonResponse())
        val fetcher = testFetcher()

        val result = fetcher.fetch(
            "source",
            testSite(),
            Fetch(url = "http://localhost:$port/old"),
            Lane.TAP,
            RunBudget.unlimited()
        )

        assertTrue(result is FetchResult.Success)
        assertEquals("https://localhost:$port/story", (result as FetchResult.Success).url)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `cross origin redirect strips cookies and validators`() = runBlocking {
        val first = startServer()
        val second = startServer()
        first.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", second.url("/moved").toString())
                .build()
        )
        second.enqueue(jsonResponse())
        val fetcher = testFetcher()
        val request = Fetch(
            url = first.url("/feed").toString(),
            headers = HeaderValues(
                mapOf(
                    "Cookie" to "session=1",
                    "X-Trace" to "kept"
                )
            )
        )

        val result = fetcher.fetch(
            "source",
            testSite(),
            request,
            Lane.TAP,
            RunBudget.unlimited(),
            validators = Validators(etag = "\"v1\"", lastModified = "Wed, 21 Oct 2015 07:28:00 GMT")
        )

        assertTrue(result is FetchResult.Success)
        val firstRequest = first.takeRequest()
        assertEquals("session=1", firstRequest.headers["Cookie"])
        assertEquals("\"v1\"", firstRequest.headers["If-None-Match"])
        val redirected = second.takeRequest()
        assertNull(redirected.headers["Cookie"])
        assertNull(redirected.headers["If-None-Match"])
        assertNull(redirected.headers["If-Modified-Since"])
        assertEquals("kept", redirected.headers["X-Trace"])
    }

    @Test
    fun `conditional request returning 304 gives NotModified`() = runBlocking {
        val server = startServer()
        server.enqueue(MockResponse.Builder().code(304).build())
        val fetcher = testFetcher()

        val result = fetcher.fetch(
            "source",
            testSite(),
            Fetch(url = server.url("/feed").toString()),
            Lane.REFRESH,
            RunBudget.unlimited(),
            validators = Validators(etag = "\"v1\"")
        )

        assertEquals(FetchResult.NotModified, result)
        assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
    }

    @Test
    fun `HTML instead of JSON is retried once after two seconds and then succeeds`() = runBlocking {
        val server = startServer()
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "text/html")
                .body("<html><body>not json</body></html>")
                .build()
        )
        server.enqueue(jsonResponse())
        val clock = MutableClock()
        val wait = RecordingWait(clock)
        val fetcher = testFetcher(clock, wait)

        val result = fetcher.fetch(
            "source",
            testSite(),
            Fetch(url = server.url("/api").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON,
            FetchResource.LIST
        )

        assertTrue(result is FetchResult.Success)
        assertEquals(2, server.requestCount)
        assertTrue(wait.waits.contains(2_000L))
    }

    @Test
    fun `wrong content type twice returns WRONG_TYPE`() = runBlocking {
        val server = startServer()
        repeat(2) {
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "text/html")
                    .body("<html><body>not json</body></html>")
                    .build()
            )
        }
        val clock = MutableClock()
        val wait = RecordingWait(clock)
        val fetcher = testFetcher(clock, wait)

        val result = fetcher.fetch(
            "source",
            testSite(),
            Fetch(url = server.url("/api").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON
        )

        assertTrue(result is FetchResult.Failed)
        assertEquals(FailureKind.WRONG_TYPE, (result as FetchResult.Failed).kind)
        assertEquals(2, server.requestCount)
        assertEquals(listOf(2_000L), wait.waits)
    }

    @Test
    fun `bot check page is detected before content type and not retried`() = runBlocking {
        val server = startServer()
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("<html><head><title>Just a moment...</title></head><body></body></html>")
                .build()
        )
        val fetcher = testFetcher(
            botChecks = BotChecks(title = listOf(RecipePattern("(?i)just a moment")))
        )

        val result = fetcher.fetch(
            "source",
            testSite(),
            Fetch(url = server.url("/api").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON
        )

        assertTrue(result is FetchResult.Failed)
        assertEquals(FailureKind.BOT_CHECK, (result as FetchResult.Failed).kind)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a security check is remembered for six hours or until the host answers`() = runBlocking {
        val server = startServer()
        val check = "<html><head><title>Just a moment...</title></head><body></body></html>"
        listOf(check, "<html><body>News</body></html>", check).forEach { body ->
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "text/html")
                    .body(body)
                    .build()
            )
        }
        val clock = MutableClock()
        val site = testSite(robots = Robots(ignore = true))
        val fetcher = testFetcher(
            clock = clock,
            botChecks = BotChecks(title = listOf(RecipePattern("(?i)just a moment")))
        )
        val url = server.url("/news").toString()
        suspend fun ask() = fetcher.fetch(
            "source",
            site,
            Fetch(url = url),
            Lane.REFRESH,
            RunBudget.unlimited()
        )

        assertFalse(fetcher.expectsBotCheck(url, site))
        ask()
        assertTrue(fetcher.expectsBotCheck(url, site))
        ask()
        assertFalse(fetcher.expectsBotCheck(url, site))
        ask()
        assertTrue(fetcher.expectsBotCheck(url, site))
        clock.nowMillis += 6L * 60 * 60 * 1_000
        assertFalse(fetcher.expectsBotCheck(url, site))
    }

    @Test
    fun `a security check after a redirect is remembered for the asked host`() = runBlocking {
        val server = startServer()
        val port = server.port
        val check = "<html><head><title>Just a moment...</title></head><body></body></html>"
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "https://other.localhost:$port/story")
                .build()
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "text/html")
                .body(check)
                .build()
        )
        val site = testSite(robots = Robots(ignore = true))
        val fetcher = testFetcher(
            botChecks = BotChecks(title = listOf(RecipePattern("(?i)just a moment")))
        )
        val url = "https://localhost:$port/news"

        val result = fetcher.fetch(
            "source",
            site,
            Fetch(url = url),
            Lane.REFRESH,
            RunBudget.unlimited()
        )

        assertTrue(result is FetchResult.Failed)
        assertEquals(FailureKind.BOT_CHECK, (result as FetchResult.Failed).kind)
        assertTrue(fetcher.expectsBotCheck(url, site))
    }

    @Test
    fun `a redirect without an address is read for a bot check`() = runBlocking {
        val server = startServer()
        repeat(2) {
            server.enqueue(
                MockResponse.Builder()
                    .code(307)
                    .addHeader("Content-Type", "text/html")
                    .body("<html><title>Redirecting</title><script>var guard_js='';</script>")
                    .build()
            )
        }
        val request = Fetch(url = server.url("/news").toString())
        val marked = testFetcher(
            botChecks = BotChecks(script = listOf(RecipePattern("guard_js")))
        ).fetch("source", testSite(), request, Lane.REFRESH, RunBudget.unlimited())
        val plain = testFetcher()
            .fetch("source", testSite(), request, Lane.REFRESH, RunBudget.unlimited())

        assertEquals(FailureKind.BOT_CHECK, (marked as FetchResult.Failed).kind)
        assertEquals(FailureKind.HTTP, (plain as FetchResult.Failed).kind)
        assertEquals("status_307", plain.detail)
    }

    @Test
    fun `too large answers fail without retry for declared and chunked bodies`() = runBlocking {
        val server = startServer()
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "text/plain")
                .body("12345678901")
                .build()
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "text/plain")
                .chunkedBody("12345678901", 4)
                .build()
        )
        val fetcher = testFetcher(
            limits = ResponseLimits(pageBytes = 10, listBytes = 20)
        )

        repeat(2) {
            val result = fetcher.fetch(
                "source",
                testSite(robots = Robots(ignore = true)),
                Fetch(url = server.url("/page$it").toString()),
                Lane.TAP,
                RunBudget.unlimited()
            )
            assertTrue(result is FetchResult.Failed)
            assertEquals(FailureKind.TOO_LARGE, (result as FetchResult.Failed).kind)
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `byte budget stops a second answer`() = runBlocking {
        val server = startServer()
        server.enqueue(MockResponse.Builder().body("1234").build())
        server.enqueue(MockResponse.Builder().body("12").build())
        val fetcher = testFetcher()
        val budget = RunBudget(maxRequests = 5, maxBytes = 5)
        val site = testSite(robots = Robots(ignore = true))

        val first = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/one").toString()),
            Lane.REFRESH,
            budget
        )
        val second = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/two").toString()),
            Lane.REFRESH,
            budget
        )

        assertTrue(first is FetchResult.Success)
        assertTrue(second is FetchResult.Failed)
        assertEquals(FailureKind.TOO_LARGE, (second as FetchResult.Failed).kind)
        assertEquals("run_byte_budget", second.detail)
        assertEquals(4L, budget.bytesUsed)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `request budget stops a second request before the network`() = runBlocking {
        val server = startServer()
        server.enqueue(MockResponse.Builder().body("ok").build())
        val fetcher = testFetcher()
        val budget = RunBudget(maxRequests = 1, maxBytes = 100)
        val site = testSite(robots = Robots(ignore = true))

        val first = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/one").toString()),
            Lane.REFRESH,
            budget
        )
        val second = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/two").toString()),
            Lane.REFRESH,
            budget
        )

        assertTrue(first is FetchResult.Success)
        assertTrue(second is FetchResult.Failed)
        assertEquals(FailureKind.TOO_LARGE, (second as FetchResult.Failed).kind)
        assertEquals("run_request_budget", second.detail)
        assertEquals(1, server.requestCount)
        assertEquals(1, budget.requestsUsed)
    }

    @Test
    fun `Retry-After pauses the host and expires with the clock`() = runBlocking {
        val server = startServer()
        server.enqueue(
            MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "5")
                .build()
        )
        val clock = MutableClock()
        val wait = RecordingWait(clock)
        val pauses = InMemoryHostPauseStore()
        val fetcher = testFetcher(clock = clock, wait = wait, pauseStore = pauses)
        val site = testSite()
        val scope = HostScope.of("localhost", "source")
        val start = clock.instant()

        val limited = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/one").toString()),
            Lane.REFRESH,
            RunBudget.unlimited()
        )

        assertTrue(limited is FetchResult.Failed)
        val failure = limited as FetchResult.Failed
        assertEquals(FailureKind.RATE_LIMITED, failure.kind)
        assertEquals(start.plusSeconds(5), failure.retryAt)
        assertEquals(start.plusSeconds(5), pauses.pausedUntil(scope))

        val blocked = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/two").toString()),
            Lane.TAP,
            RunBudget.unlimited()
        )
        assertTrue(blocked is FetchResult.Failed)
        assertEquals(FailureKind.RATE_LIMITED, (blocked as FetchResult.Failed).kind)
        assertEquals(start.plusSeconds(5), blocked.retryAt)
        assertEquals(1, server.requestCount)

        clock.advance(5_001L)
        server.enqueue(jsonResponse())
        val allowed = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/three").toString()),
            Lane.TAP,
            RunBudget.unlimited()
        )
        assertTrue(allowed is FetchResult.Success)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `Retry-After is capped at twenty four hours and accepts an HTTP date`() = runBlocking {
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse.Builder()
                        .code(429)
                        .addHeader("Retry-After", "999999")
                        .build()
            }
        )
        val clock = MutableClock()
        val wait = RecordingWait(clock)
        val pauses = InMemoryHostPauseStore()
        val fetcher = testFetcher(clock = clock, wait = wait, pauseStore = pauses)
        val site = testSite(robots = Robots(ignore = true))

        val huge = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/limited").toString()),
            Lane.REFRESH,
            RunBudget.unlimited()
        )
        assertEquals(
            clock.instant().plusSeconds(24 * 60 * 60),
            (huge as FetchResult.Failed).retryAt
        )

        val date = ZonedDateTime.ofInstant(clock.instant().plusSeconds(10), ZoneOffset.UTC)
            .format(DateTimeFormatter.RFC_1123_DATE_TIME)
        val other = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse.Builder()
                        .code(503)
                        .addHeader("Retry-After", date)
                        .build()
            }
        )
        val datedSite = testSite(
            domains = listOf("localhost"),
            robots = Robots(ignore = true)
        )
        val result = fetcher.fetch(
            "source2",
            datedSite,
            Fetch(url = other.url("/limited").toString()),
            Lane.REFRESH,
            RunBudget.unlimited()
        )

        assertEquals(clock.instant().plusSeconds(10), (result as FetchResult.Failed).retryAt)
    }

    @Test
    fun `shared site host pause is scoped by host and source`() = runBlocking {
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.url.encodedPath == "/limited") {
                        MockResponse.Builder()
                            .code(429)
                            .addHeader("Retry-After", "3600")
                            .build()
                    } else {
                        jsonResponse()
                    }
            }
        )
        val clock = MutableClock()
        val wait = RecordingWait(clock)
        val pauses = InMemoryHostPauseStore()
        val fetcher = testFetcher(clock = clock, wait = wait, pauseStore = pauses)
        val site = testSite(
            domains = listOf("publisher.example"),
            hosts = listOf("shared.example"),
            robots = Robots(ignore = true)
        )
        val base = "https://shared.example:${server.port}"

        val limited = fetcher.fetch(
            "one",
            site,
            Fetch(url = "$base/limited"),
            Lane.REFRESH,
            RunBudget.unlimited()
        )
        assertTrue(limited is FetchResult.Failed)
        assertEquals(
            clock.instant().plusSeconds(3600),
            pauses.pausedUntil(HostScope.of("shared.example", "one"))
        )
        assertNull(pauses.pausedUntil(HostScope.of("shared.example", "two")))

        val otherSource = fetcher.fetch(
            "two",
            site,
            Fetch(url = "$base/ok"),
            Lane.REFRESH,
            RunBudget.unlimited()
        )
        assertTrue(otherSource is FetchResult.Success)

        val sameSource = fetcher.fetch(
            "one",
            site,
            Fetch(url = "$base/ok"),
            Lane.TAP,
            RunBudget.unlimited()
        )
        assertTrue(sameSource is FetchResult.Failed)
        assertEquals(FailureKind.RATE_LIMITED, (sameSource as FetchResult.Failed).kind)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `five hundred responses retry three times and return HTTP failure`() = runBlocking {
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse.Builder().code(500).build()
            }
        )
        val clock = MutableClock()
        val wait = RecordingWait(clock)
        val fetcher = testFetcher(clock = clock, wait = wait)

        val result = fetcher.fetch(
            "source",
            testSite(robots = Robots(ignore = true)),
            Fetch(url = server.url("/down").toString()),
            Lane.TAP,
            RunBudget.unlimited()
        )

        assertTrue(result is FetchResult.Failed)
        assertEquals(FailureKind.HTTP, (result as FetchResult.Failed).kind)
        assertEquals(3, server.requestCount)
        assertEquals(listOf(1_000L, 2_000L), wait.waits)
    }

    @Test
    fun `identical GET requests in flight are shared into one network call`() = runBlocking {
        val seen = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    seen.complete(Unit)
                    release.await(5, TimeUnit.SECONDS)
                    return jsonResponse("{\"shared\":true}")
                }
            }
        )
        val clock = MutableClock()
        val wait = RecordingWait(clock)
        val fetcher = testFetcher(clock = clock, wait = wait)
        val site = testSite(robots = Robots(ignore = true))
        val firstResult = CompletableDeferred<FetchResult>()
        val secondResult = CompletableDeferred<FetchResult>()
        val jobs = listOf(
            launch {
                firstResult.complete(
                    fetcher.fetch(
                        "source",
                        site,
                        Fetch(url = server.url("/shared").toString()),
                        Lane.REFRESH,
                        RunBudget.unlimited()
                    )
                )
            },
            launch {
                secondResult.complete(
                    fetcher.fetch(
                        "source",
                        site,
                        Fetch(url = server.url("/shared").toString()),
                        Lane.REFRESH,
                        RunBudget.unlimited()
                    )
                )
            }
        )
        seen.await()
        repeat(5) { yield() }
        release.countDown()
        jobs.forEach { it.join() }

        val first = firstResult.await()
        val second = secondResult.await()
        assertTrue(first is FetchResult.Success)
        assertTrue(second is FetchResult.Success)
        val sharedFirst = first as FetchResult.Success
        val sharedSecond = second as FetchResult.Success
        assertEquals(sharedFirst.bodyText(), sharedSecond.bodyText())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `cancellation aborts the call while reading a body`() = runBlocking {
        val bodyStarted = CountDownLatch(1)
        val releaseBody = CountDownLatch(1)
        val writeFinished = CountDownLatch(1)
        val prefix = "{\"ok\":".toByteArray()
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = object : MockResponseBody {
                        override val contentLength: Long = (prefix.size + 32_768).toLong()

                        override fun writeTo(sink: BufferedSink) {
                            try {
                                sink.write(prefix)
                                sink.flush()
                                bodyStarted.countDown()
                                releaseBody.await(5, TimeUnit.SECONDS)
                                sink.write(ByteArray(32_768) { 'x'.code.toByte() })
                                sink.flush()
                            } finally {
                                writeFinished.countDown()
                            }
                        }
                    }
                    return MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "application/json")
                        .body(body)
                        .build()
                }
            }
        )
        val fetcher = testFetcher()
        val result = CompletableDeferred<FetchResult?>()
        val job = launch(Dispatchers.Default) {
            try {
                result.complete(
                    fetcher.fetch(
                        "source",
                        testSite(robots = Robots(ignore = true)),
                        Fetch(url = server.url("/slow").toString()),
                        Lane.TAP,
                        RunBudget.unlimited()
                    )
                )
            } catch (cancelled: CancellationException) {
                result.complete(null)
            }
        }
        try {
            assertTrue(bodyStarted.await(5, TimeUnit.SECONDS))
            withContext(Dispatchers.Default) {
                repeat(50) { yield() }
            }
            job.cancel()
            val joined = withTimeoutOrNull(2_000) { job.join() }
            assertNotNull("cancelled fetch should stop before the body is released", joined)
            assertNull("the call should report cancellation", result.await())
            releaseBody.countDown()
            assertTrue(writeFinished.await(5, TimeUnit.SECONDS))
        } finally {
            releaseBody.countDown()
            job.cancelAndJoin()
        }
    }

    @Test
    fun `a sharer takes over when the owner is cancelled`() = runBlocking {
        val firstSeen = CompletableDeferred<Unit>()
        val releaseFirst = CountDownLatch(1)
        val requests = AtomicInteger(0)
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (requests.getAndIncrement() == 0) {
                        firstSeen.complete(Unit)
                        releaseFirst.await(5, TimeUnit.SECONDS)
                    }
                    return jsonResponse()
                }
            }
        )
        val fetcher = testFetcher()
        val site = testSite(robots = Robots(ignore = true))
        val ownerFinished = CompletableDeferred<FetchResult?>()
        val ownerJob = launch {
            try {
                ownerFinished.complete(
                    fetcher.fetch(
                        "source",
                        site,
                        Fetch(url = server.url("/shared").toString()),
                        Lane.REFRESH,
                        RunBudget.unlimited()
                    )
                )
            } catch (cancelled: CancellationException) {
                ownerFinished.complete(null)
            }
        }
        assertNotNull(withTimeoutOrNull(5_000) { firstSeen.await() })
        val sharerFinished = CompletableDeferred<FetchResult?>()
        val sharerJob = launch {
            try {
                sharerFinished.complete(
                    fetcher.fetch(
                        "source",
                        site,
                        Fetch(url = server.url("/shared").toString()),
                        Lane.TAP,
                        RunBudget.unlimited()
                    )
                )
            } catch (cancelled: CancellationException) {
                sharerFinished.complete(null)
            }
        }
        try {
            repeat(5) { yield() }
            ownerJob.cancel()
            val ownerJoined = withTimeoutOrNull(1_000) { ownerJob.join() }
            releaseFirst.countDown()
            val sharerResult = withTimeoutOrNull(3_000) { sharerFinished.await() }
            assertNotNull("owner cancellation should finish promptly", ownerJoined)
            assertTrue(sharerResult is FetchResult.Success)
            assertEquals(2, server.requestCount)
        } finally {
            releaseFirst.countDown()
            ownerJob.cancelAndJoin()
            sharerJob.cancelAndJoin()
        }
    }

    @Test
    fun `tap joining a waiting refresh raises the shared request to tap`() = runBlocking {
        val server = startServer(JsonDispatcher())
        val clock = MutableClock()
        val deferredWait = DeferredWait(clock)
        val scheduler = RequestScheduler(
            nowMillis = { clock.millis() },
            wait = { deferredWait.wait(it) }
        )
        val fetcher = HttpFetcher(
            baseClient = trustedClient(),
            clock = clock,
            wait = { deferredWait.wait(it) },
            scheduler = scheduler,
            robotsPolicy = RobotsPolicy(store = freshRobotsStore(clock), clock = clock)
        )
        val site = testSite(robots = Robots(ignore = true))
        val seed = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/seed").toString()),
            Lane.TAP,
            RunBudget.unlimited()
        )
        assertTrue(seed is FetchResult.Success)
        val ownerResult = CompletableDeferred<FetchResult>()
        val ownerJob = launch {
            ownerResult.complete(
                fetcher.fetch(
                    "source",
                    site,
                    Fetch(url = server.url("/target").toString()),
                    Lane.REFRESH,
                    RunBudget.unlimited()
                )
            )
        }
        val tapResult = CompletableDeferred<FetchResult>()
        var tapJob: kotlinx.coroutines.Job? = null
        try {
            var turns = 0
            while (deferredWait.waits.isEmpty() && turns++ < 100) yield()
            assertEquals(listOf(2_000L), deferredWait.waits)
            tapJob = launch {
                tapResult.complete(
                    fetcher.fetch(
                        "source",
                        site,
                        Fetch(url = server.url("/target").toString()),
                        Lane.TAP,
                        RunBudget.unlimited()
                    )
                )
            }
            turns = 0
            while (deferredWait.waits.size < 2 && turns++ < 100) yield()
            assertEquals(listOf(2_000L, 500L), deferredWait.waits)
            assertTrue(deferredWait.releaseOne())
            repeat(10) { yield() }
            val owner = withTimeoutOrNull(3_000) { ownerResult.await() }
            val tap = withTimeoutOrNull(3_000) { tapResult.await() }
            assertTrue(owner is FetchResult.Success)
            assertTrue(tap is FetchResult.Success)
            assertEquals(2, server.requestCount)
        } finally {
            while (deferredWait.releaseOne()) yield()
            ownerJob.cancelAndJoin()
            tapJob?.cancelAndJoin()
        }
    }

    @Test
    fun `bot checks run on error answers and 503 retry after wins with header`() = runBlocking {
        val botPage =
            "<html><head><title>Just a moment...</title></head><body></body></html>"
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (
                    request.url.encodedPath
                ) {
                    "/bot403" -> MockResponse.Builder()
                        .code(403)
                        .addHeader("Content-Type", "text/html")
                        .body(botPage)
                        .build()

                    "/bot503" -> MockResponse.Builder()
                        .code(503)
                        .addHeader("Content-Type", "text/html")
                        .body(botPage)
                        .build()

                    "/pause503" -> MockResponse.Builder()
                        .code(503)
                        .addHeader("Content-Type", "text/html")
                        .addHeader("Retry-After", "10")
                        .body(botPage)
                        .build()

                    else -> jsonResponse()
                }
            }
        )
        val clock = MutableClock()
        val wait = RecordingWait(clock)
        val fetcher = testFetcher(
            clock = clock,
            wait = wait,
            botChecks = BotChecks(title = listOf(RecipePattern("(?i)just a moment")))
        )
        val site = testSite(robots = Robots(ignore = true))

        val forbidden = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/bot403").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON
        )
        assertEquals(FailureKind.BOT_CHECK, (forbidden as FetchResult.Failed).kind)

        val noRetryAfter = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/bot503").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON
        )
        assertEquals(FailureKind.BOT_CHECK, (noRetryAfter as FetchResult.Failed).kind)

        val paused = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/pause503").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON
        )
        assertEquals(FailureKind.RATE_LIMITED, (paused as FetchResult.Failed).kind)
    }

    @Test
    fun `invented text and script challenge pages fail as bot checks on 403 and 503`() =
        runBlocking {
            val server = startServer(
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse = when (
                        request.url.encodedPath
                    ) {
                        "/text403" -> MockResponse.Builder()
                            .code(403)
                            .addHeader("Content-Type", "text/html")
                            .body(
                                "<html><head><title>Service notice</title></head>" +
                                    "<body><p>Please verify you are human to continue.</p>" +
                                    "</body></html>"
                            )
                            .build()

                        else -> MockResponse.Builder()
                            .code(503)
                            .addHeader("Content-Type", "text/html")
                            .body(
                                "<html><head><title>Loading</title></head>" +
                                    "<body><script>window._cf_chl_opt = {};</script>" +
                                    "</body></html>"
                            )
                            .build()
                    }
                }
            )
            val fetcher = testFetcher(
                botChecks = BotChecks(
                    title = listOf(RecipePattern("(?i)^just\\s+a\\s+moment\\.*$")),
                    text = listOf(RecipePattern("(?i)verify(?:ing)? you are (?:a )?human")),
                    script = listOf(RecipePattern("(?i)_cf_chl_opt"))
                )
            )
            val site = testSite(robots = Robots(ignore = true))
            val forbidden = fetcher.fetch(
                "source",
                site,
                Fetch(url = server.url("/text403").toString()),
                Lane.TAP,
                RunBudget.unlimited(),
                ExpectedContent.JSON
            )
            assertEquals(FailureKind.BOT_CHECK, (forbidden as FetchResult.Failed).kind)
            val unavailable = fetcher.fetch(
                "source",
                site,
                Fetch(url = server.url("/script503").toString()),
                Lane.TAP,
                RunBudget.unlimited(),
                ExpectedContent.JSON
            )
            assertEquals(FailureKind.BOT_CHECK, (unavailable as FetchResult.Failed).kind)
        }

    @Test
    fun `HTTP failures carry status and bounded body text`() = runBlocking {
        val invalidJson = "{\"code\":\"rest_post_invalid_page_number\",\"message\":" +
            "\"The page number requested is larger than the number of pages available.\"}"
        val largeBody = "{\"x\":\"" + "a".repeat(300 * 1024) + "\"}"
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (
                    request.url.encodedPath
                ) {
                    "/invalid" -> MockResponse.Builder()
                        .code(400)
                        .addHeader("Content-Type", "application/json")
                        .body(invalidJson)
                        .build()

                    else -> MockResponse.Builder()
                        .code(400)
                        .addHeader("Content-Type", "application/json")
                        .body(largeBody)
                        .build()
                }
            }
        )
        val fetcher = testFetcher()
        val site = testSite(robots = Robots(ignore = true))

        val invalid = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/invalid").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON,
            FetchResource.LIST
        )
        val invalidFailure = invalid as FetchResult.Failed
        assertEquals(FailureKind.HTTP, invalidFailure.kind)
        assertEquals(400, invalidFailure.status)
        assertEquals(invalidJson, invalidFailure.bodyText)

        val large = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/large").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON,
            FetchResource.LIST
        )
        val largeFailure = large as FetchResult.Failed
        assertEquals(400, largeFailure.status)
        assertTrue((largeFailure.bodyText?.length ?: 0) in 1..(256 * 1024))
    }

    @Test
    fun `bot checks inspect only HTML answers within the first 128 KB`() = runBlocking {
        val jsonBody = "{\"html\":\"<html><head><title>Just a moment...</title></head></html>\"}"
        val longHtml = "<html><head>" + "a".repeat(140 * 1024) +
            "<title>Just a moment...</title></head><body></body></html>"
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (
                    request.url.encodedPath
                ) {
                    "/json" -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "application/json")
                        .body(jsonBody)
                        .build()

                    else -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html")
                        .body(longHtml)
                        .build()
                }
            }
        )
        val fetcher = testFetcher(
            botChecks = BotChecks(title = listOf(RecipePattern("(?i)just a moment")))
        )
        val site = testSite(robots = Robots(ignore = true))

        val jsonResult = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/json").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON
        )
        assertTrue(jsonResult is FetchResult.Success)

        val longResult = fetcher.fetch(
            "source",
            site,
            Fetch(url = server.url("/long").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.HTML
        )
        assertTrue(longResult is FetchResult.Success)
    }

    @Test
    fun `content type accepts expected shape even with wrong header`() = runBlocking {
        val feed = "<?xml version=\"1.0\"?><rss version=\"2.0\"><channel>" +
            "<title>News</title></channel></rss>"
        val json = "{\"ok\":true}"
        val largeJson = "{\"ok\":true,\"pad\":\"" + "x".repeat(300 * 1024) + "\"}"
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (
                    request.url.encodedPath
                ) {
                    "/feed-html" -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html; charset=utf-8")
                        .body(feed)
                        .build()

                    "/feed-plain" -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/plain")
                        .body(feed)
                        .build()

                    "/json-html" -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html")
                        .body(largeJson)
                        .build()

                    else -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/javascript")
                        .body(json)
                        .build()
                }
            }
        )
        val fetcher = testFetcher()
        val site = testSite(robots = Robots(ignore = true))
        val cases = listOf(
            "/feed-html" to ExpectedContent.XML,
            "/feed-plain" to ExpectedContent.XML,
            "/json-html" to ExpectedContent.JSON,
            "/json-js" to ExpectedContent.JSON
        )

        cases.forEach { (path, expected) ->
            val result = fetcher.fetch(
                "source",
                site,
                Fetch(url = server.url(path).toString()),
                Lane.TAP,
                RunBudget.unlimited(),
                expected
            )
            assertTrue("$path should be accepted as $expected", result is FetchResult.Success)
        }
    }

    @Test
    fun `JSON expected rejects a body starting with a tag despite the header`() = runBlocking {
        val server = startServer(
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "application/json")
                        .body("<html><body>not json</body></html>")
                        .build()
            }
        )
        val clock = MutableClock()
        val wait = RecordingWait(clock)
        val fetcher = testFetcher(clock, wait)

        val result = fetcher.fetch(
            "source",
            testSite(),
            Fetch(url = server.url("/api").toString()),
            Lane.TAP,
            RunBudget.unlimited(),
            ExpectedContent.JSON
        )

        assertTrue(result is FetchResult.Failed)
        assertEquals(FailureKind.WRONG_TYPE, (result as FetchResult.Failed).kind)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `content type sniffing table accepts valid shapes and rejects others`() {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val wordpressFeed = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<rss version=\"2.0\" xmlns:content=\"http://purl.org/rss/1.0/modules/content/\">" +
            "<channel><title>News</title></channel></rss>"
        val htmlError = "<!DOCTYPE html><html><head><title>Error</title></head>" +
            "<body>Not found</body></html>"
        val xhtml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<!DOCTYPE html><html xmlns=\"http://www.w3.org/1999/xhtml\">" +
            "<body>Hello</body></html>"
        data class Case(
            val name: String,
            val expected: ExpectedContent,
            val contentType: String?,
            val body: ByteArray,
            val accepted: Boolean
        )
        fun textCase(
            name: String,
            expected: ExpectedContent,
            contentType: String?,
            body: String,
            accepted: Boolean
        ) = Case(name, expected, contentType, body.toByteArray(), accepted)
        val cases = listOf(
            textCase("html li fragment", ExpectedContent.HTML, "text/html", "<li>Older</li>", true),
            textCase(
                "html a fragment",
                ExpectedContent.HTML,
                "text/html",
                "<a href=\"/2\">More</a>",
                true
            ),
            textCase(
                "html ul fragment",
                ExpectedContent.HTML,
                "text/html",
                "<ul><li>One</li></ul>",
                true
            ),
            textCase(
                "html tr fragment",
                ExpectedContent.HTML,
                "text/html",
                "<tr><td>One</td></tr>",
                true
            ),
            textCase("html h2 fragment", ExpectedContent.HTML, "text/html", "<h2>Older</h2>", true),
            textCase(
                "html main fragment",
                ExpectedContent.HTML,
                "text/html",
                "<main>Body</main>",
                true
            ),
            textCase(
                "html img fragment",
                ExpectedContent.HTML,
                "text/html",
                "<img src=\"/a.png\">",
                true
            ),
            textCase(
                "html style fragment",
                ExpectedContent.HTML,
                "text/html",
                "<style>p{}</style>",
                true
            ),
            textCase("html plain text", ExpectedContent.HTML, "text/html", "No more stories", true),
            textCase("html empty", ExpectedContent.HTML, "text/html", "", true),
            textCase("html no header fragment", ExpectedContent.HTML, null, "<li>Older</li>", true),
            textCase(
                "xhtml with declaration and doctype",
                ExpectedContent.HTML,
                "application/xhtml+xml",
                xhtml,
                true
            ),
            textCase(
                "html object with text plain header",
                ExpectedContent.HTML,
                "text/plain",
                "{\"ok\":true}",
                false
            ),
            Case(
                "html array with no header",
                ExpectedContent.HTML,
                null,
                "[1,2,3]".toByteArray(),
                false
            ),
            textCase(
                "html object with html header",
                ExpectedContent.HTML,
                "text/html",
                "{\"ok\":true}",
                true
            ),
            textCase(
                "wordpress feed served as text html",
                ExpectedContent.HTML,
                "text/html; charset=UTF-8",
                wordpressFeed,
                false
            ),
            textCase(
                "atom feed root for html",
                ExpectedContent.HTML,
                "text/html",
                "<feed xmlns=\"http://www.w3.org/2005/Atom\"></feed>",
                false
            ),
            textCase(
                "rdf root for html",
                ExpectedContent.HTML,
                "text/html",
                "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"></rdf:RDF>",
                false
            ),
            textCase(
                "urlset root for html",
                ExpectedContent.HTML,
                "text/html",
                "<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\"></urlset>",
                false
            ),
            textCase(
                "sitemapindex root for html",
                ExpectedContent.HTML,
                "text/html",
                "<sitemapindex xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\"></sitemapindex>",
                false
            ),
            textCase(
                "feed after comment for html",
                ExpectedContent.HTML,
                "text/html",
                "<?xml version=\"1.0\"?><!-- feed --><rss version=\"2.0\"></rss>",
                false
            ),
            textCase(
                "wordpress feed as rss",
                ExpectedContent.XML,
                "application/rss+xml",
                wordpressFeed,
                true
            ),
            Case(
                "xml with bom comment doctype and urlset",
                ExpectedContent.XML,
                "application/xml",
                utf8Bom + (
                    "  <?xml version=\"1.0\"?><!-- map -->" +
                        "<!DOCTYPE urlset [<!ELEMENT urlset ANY>]>" +
                        "<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\"></urlset>"
                    ).toByteArray(),
                true
            ),
            textCase(
                "xml atom feed",
                ExpectedContent.XML,
                "application/atom+xml",
                "<feed xmlns=\"http://www.w3.org/2005/Atom\"></feed>",
                true
            ),
            textCase(
                "xml rdf feed",
                ExpectedContent.XML,
                "text/plain",
                "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"></rdf:RDF>",
                true
            ),
            textCase(
                "xml sitemapindex",
                ExpectedContent.XML,
                "application/xml",
                "<sitemapindex></sitemapindex>",
                true
            ),
            textCase(
                "xml any root element",
                ExpectedContent.XML,
                "application/xml",
                "<root></root>",
                true
            ),
            textCase(
                "xml html root after doctype",
                ExpectedContent.XML,
                "application/xml",
                "<?xml version=\"1.0\"?><!DOCTYPE html><html></html>",
                false
            ),
            textCase(
                "xml head root",
                ExpectedContent.XML,
                "application/xml",
                "<head></head>",
                false
            ),
            textCase(
                "xml body root",
                ExpectedContent.XML,
                "application/xml",
                "<body></body>",
                false
            ),
            textCase(
                "html error page served as rss",
                ExpectedContent.XML,
                "application/rss+xml",
                htmlError,
                false
            ),
            textCase("xml empty", ExpectedContent.XML, "application/xml", "", false),
            textCase("xml plain text", ExpectedContent.XML, "application/xml", "not xml", false),
            textCase(
                "json object",
                ExpectedContent.JSON,
                "application/json",
                "{\"ok\":true}",
                true
            ),
            textCase("json array", ExpectedContent.JSON, null, "[1,2]", true),
            textCase(
                "json object html header",
                ExpectedContent.JSON,
                "text/html",
                "{\"ok\":true}",
                true
            ),
            textCase("json null", ExpectedContent.JSON, "application/json", "null", true),
            textCase("json true", ExpectedContent.JSON, "application/json", "true", true),
            textCase("json false", ExpectedContent.JSON, "application/json", "false", true),
            textCase("json number", ExpectedContent.JSON, "application/json", "42", true),
            textCase("json string", ExpectedContent.JSON, "application/json", "\"ok\"", true),
            textCase("json null text plain", ExpectedContent.JSON, "text/plain", "null", false),
            textCase("json true html", ExpectedContent.JSON, "text/html", "true", false),
            textCase("json false text plain", ExpectedContent.JSON, "text/plain", "false", false),
            textCase("json number text plain", ExpectedContent.JSON, "text/plain", "42", false),
            textCase("json string html", ExpectedContent.JSON, "text/html", "\"ok\"", false),
            textCase("json empty", ExpectedContent.JSON, "application/json", "", false),
            textCase("json plain text", ExpectedContent.JSON, "application/json", "hello", false)
        )
        cases.forEach { case ->
            assertEquals(
                "${case.name}: expected ${case.expected}, header ${case.contentType}",
                case.accepted,
                contentTypeMatches(case.expected, case.contentType, case.body)
            )
        }
    }

    @Test
    fun `bot checks see xhtml pages with declaration and doctype`() {
        val page = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<!DOCTYPE html><html xmlns=\"http://www.w3.org/1999/xhtml\">" +
            "<head><title>Just a moment...</title></head><body></body></html>"
        val checks = BotChecks(title = listOf(RecipePattern("(?i)just a moment")))
        assertTrue(checks.matches(page))
    }

    private class JsonDispatcher : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":true}")
                .build()
    }
}
