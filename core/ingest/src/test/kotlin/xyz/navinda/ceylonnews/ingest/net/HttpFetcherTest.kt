package xyz.navinda.ceylonnews.ingest.net

import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    private class JsonDispatcher : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":true}")
                .build()
    }
}
