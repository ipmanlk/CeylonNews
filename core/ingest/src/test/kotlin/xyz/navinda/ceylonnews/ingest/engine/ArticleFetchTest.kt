package xyz.navinda.ceylonnews.ingest.engine

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.net.MutableClock
import xyz.navinda.ceylonnews.ingest.net.TestTls
import xyz.navinda.ceylonnews.ingest.net.testFetcher
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleImage
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.BrowserOverride
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.HeaderValues
import xyz.navinda.ceylonnews.ingest.recipe.HttpMethod
import xyz.navinda.ceylonnews.ingest.recipe.Prepare
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.recipe.Via

class ArticleFetchTest {
    private val support = ArticleTestSupport
    private val servers = mutableListOf<MockWebServer>()

    private fun startServer(): MockWebServer {
        val server = MockWebServer()
        server.useHttps(TestTls.serverSocketFactory)
        server.start()
        servers += server
        return server
    }

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.close() } }
    }

    private fun origin(server: MockWebServer): String =
        server.url("/").toString().trimEnd('/')

    @Test
    fun `http page fetch expands ref placeholders and query parameters`() = runTest {
        val server = startServer()
        val origin = origin(server)
        val html = support.pageHtml(
            "<p>The ferry terminal reopened with a new schedule for morning commuters.</p>"
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "text/html; charset=utf-8")
                .body(html)
                .build()
        )
        val entry = ArticleSource(
            kind = ArticleAs.PAGE,
            fetch = Fetch(
                url = "$origin/story/{ref}",
                via = listOf(Via.HTTP),
                query = mapOf("q" to JsonPrimitive("{ref}")),
                headers = HeaderValues(mapOf("X-Ref" to "{ref}"))
            )
        )
        val recipe = support.recipe(domains = listOf("localhost"), from = listOf(entry))
        val runner = support.runner(fetcher = testFetcher())
        val storyUrl = "$origin/story/7"

        val fetched = runner.fetch(recipe, ArticleRef(url = storyUrl, ref = "7"), Lane.TAP)

        assertEquals(ArticleAs.PAGE, fetched.kind)
        val request = server.takeRequest()
        assertEquals("/story/7", request.url.encodedPath)
        assertEquals("7", request.url.queryParameter("q"))
        assertEquals("7", request.headers["X-Ref"])
        val result = runner.process(recipe, fetched)
        assertTrue(result is ArticleResult.Success)
        assertEquals(ArticleAs.PAGE, (result as ArticleResult.Success).source)
    }

    @Test
    fun `http json fetch accepts json and skips json entry without ref`() = runTest {
        val server = startServer()
        val origin = origin(server)
        val json = "{" +
            "\"title\":{\"rendered\":\"Ferry notice\"}," +
            "\"content\":{\"rendered\":\"<p>The ferry will leave at noon from the old " +
            "jetty and reach the island terminal.</p>\"}}"

        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json; charset=utf-8")
                .body(json)
                .build()
        )
        val entry = ArticleSource(
            kind = ArticleAs.JSON,
            fetch = Fetch(url = "$origin/wp-json/posts/{ref}", via = listOf(Via.HTTP)),
            body = Value.One(Extractor(json = "content.rendered")),
            title = Value.One(Extractor(json = "title.rendered"))
        )
        val recipe = support.recipe(domains = listOf("localhost"), from = listOf(entry))
        val runner = support.runner(fetcher = testFetcher())
        val storyUrl = "$origin/news/9"

        val fetched = runner.fetch(recipe, ArticleRef(url = storyUrl, ref = "9"), Lane.TAP)

        assertEquals(ArticleAs.JSON, fetched.kind)
        assertTrue(server.takeRequest().url.encodedPath.contains("/wp-json/posts/9"))
        val success = runner.process(recipe, fetched)
        assertTrue(success is ArticleResult.Success)
        assertEquals("Ferry notice", (success as ArticleResult.Success).title)

        val missingRef = runner.fetch(
            recipe,
            ArticleRef(url = storyUrl, ref = null),
            Lane.TAP
        )
        assertEquals(FailureKind.NO_BODY, missingRef.failure)
        assertTrue(missingRef.tried.contains("json:no_ref"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `browser prepare takes a token caches for ten minutes and merges settings`() =
        runTest {
            val clock = MutableClock()
            val renderer = RecordingRenderer { request ->
                when {
                    request.url.startsWith("https://example.lk/token") ->
                        RenderResult.Data("""{"token":"secret"}""", finalUrl = request.url)

                    else -> RenderResult.Data(
                        """{"title":"Prepared story","content":{"rendered":"<p>The prepared request carried the token and returned the report.</p>"}}""",
                        finalUrl = request.url
                    )
                }
            }
            val prepare = Prepare(
                fetch = Fetch(url = "https://example.lk/token", via = listOf(Via.BROWSER)),
                take = mapOf("token" to Value.One(Extractor(json = "token")))
            )
            val entry = ArticleSource(
                kind = ArticleAs.JSON,
                fetch = Fetch(
                    url = "https://example.lk/api/{ref}",
                    via = listOf(Via.BROWSER),
                    query = mapOf("key" to JsonPrimitive("{token}")),
                    prepare = prepare,
                    browser = BrowserOverride(quietMs = 1234)
                ),
                body = Value.One(Extractor(json = "content.rendered")),
                title = Value.One(Extractor(json = "title"))
            )
            val recipe = support.recipe(from = listOf(entry))
            val runner = support.runner(
                renderer = renderer,
                clock = clock,
                sourceId = "prepare-source"
            )
            val ref = ArticleRef(url = "https://example.lk/news/5", ref = "5")

            val first = runner.fetch(recipe, ref, Lane.TAP)

            assertEquals(ArticleAs.JSON, first.kind)
            assertEquals(
                listOf(
                    "https://example.lk/token",
                    "https://example.lk/api/5?key=secret"
                ),
                renderer.requests.map { it.url }
            )
            assertEquals(1234, renderer.requests[1].browser.quietMs)
            val processed = runner.process(recipe, first)
            assertTrue(processed is ArticleResult.Success)
            assertEquals("Prepared story", (processed as ArticleResult.Success).title)

            val second = runner.fetch(recipe, ref, Lane.TAP)
            assertEquals(ArticleAs.JSON, second.kind)
            assertEquals(3, renderer.requests.size)
            assertEquals("https://example.lk/api/5?key=secret", renderer.requests[2].url)

            clock.advance(11L * 60L * 1000L)
            val third = runner.fetch(recipe, ref, Lane.TAP)
            assertEquals(ArticleAs.JSON, third.kind)
            assertEquals(5, renderer.requests.size)
            assertEquals("https://example.lk/token", renderer.requests[3].url)
            assertEquals("https://example.lk/api/5?key=secret", renderer.requests[4].url)
        }

    @Test
    fun `prepare missing token and nested prepare fail as wrong type`() = runTest {
        val missingRenderer = RecordingRenderer {
            RenderResult.Data("""{"other":"value"}""", finalUrl = it.url)
        }
        val prepare = Prepare(
            fetch = Fetch(url = "https://example.lk/token", via = listOf(Via.BROWSER)),
            take = mapOf("token" to Value.One(Extractor(json = "token")))
        )
        val entry = ArticleSource(
            kind = ArticleAs.JSON,
            fetch = Fetch(
                url = "https://example.lk/api",
                via = listOf(Via.BROWSER),
                prepare = prepare
            ),
            body = Value.One(Extractor(json = "content.rendered"))
        )
        val runner = support.runner(renderer = missingRenderer)

        val missing = runner.fetch(
            support.recipe(from = listOf(entry)),
            ArticleRef(url = "https://example.lk/news/5"),
            Lane.TAP
        )

        assertEquals(FailureKind.WRONG_TYPE, missing.failure)
        assertEquals("missing_token", missing.detail)

        val nestedRenderer = RecordingRenderer { error("renderer should not run") }
        val inner = Prepare(
            fetch = Fetch(url = "https://example.lk/inner", via = listOf(Via.BROWSER)),
            take = mapOf("innerToken" to Value.One(Extractor(json = "token")))
        )
        val nested = Prepare(
            fetch = Fetch(
                url = "https://example.lk/prepare",
                via = listOf(Via.BROWSER),
                prepare = inner
            ),
            take = mapOf("token" to Value.One(Extractor(css = "p")))
        )
        val nestedEntry = ArticleSource(
            kind = ArticleAs.JSON,
            fetch = Fetch(
                url = "https://example.lk/api",
                via = listOf(Via.BROWSER),
                prepare = nested
            ),
            body = Value.One(Extractor(json = "content.rendered"))
        )
        val nestedRunner = support.runner(renderer = nestedRenderer)

        val nestedRaw = nestedRunner.fetch(
            support.recipe(from = listOf(nestedEntry)),
            ArticleRef(url = "https://example.lk/news/5"),
            Lane.TAP
        )

        assertEquals(FailureKind.WRONG_TYPE, nestedRaw.failure)
        assertEquals("nested_prepare", nestedRaw.detail)
        assertTrue(nestedRenderer.requests.isEmpty())
    }

    @Test
    fun `browser rejects post and background and missing renderer`() = runTest {
        val goodRenderer = RecordingRenderer { error("renderer should not run") }
        val url = "https://example.lk/news/5"
        val postEntry = ArticleSource(
            kind = ArticleAs.PAGE,
            fetch = Fetch(
                url = "{url}",
                via = listOf(Via.BROWSER),
                method = HttpMethod.POST
            )
        )
        val postRecipe = support.recipe(from = listOf(postEntry))
        val postRunner = support.runner(renderer = goodRenderer)

        val post = postRunner.fetch(postRecipe, ArticleRef(url = url), Lane.TAP)
        assertEquals(FailureKind.WRONG_TYPE, post.failure)
        assertEquals("browser_post", post.detail)

        val backgroundRenderer = RecordingRenderer { error("renderer should not run") }
        val backgroundRunner = support.runner(renderer = backgroundRenderer)
        val background = backgroundRunner.fetch(
            support.recipe(from = listOf(support.page())),
            ArticleRef(url = url),
            Lane.BACKGROUND
        )
        assertEquals(FailureKind.NEEDS_FOREGROUND, background.failure)
        assertEquals("browser_foreground", background.detail)

        val noRenderer = support.runner(renderer = null)
        val missing = noRenderer.fetch(
            support.recipe(from = listOf(support.page())),
            ArticleRef(url = url),
            Lane.TAP
        )
        assertEquals(FailureKind.NEEDS_FOREGROUND, missing.failure)
        assertEquals("browser_foreground", missing.detail)
        assertTrue(goodRenderer.requests.isEmpty())
        assertTrue(backgroundRenderer.requests.isEmpty())
    }

    @Test
    fun `http bot check falls back to browser while http error does not`() = runTest {
        val server = startServer()
        val origin = origin(server)
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "text/html; charset=utf-8")
                .body("<html><head><title>Just a moment</title></head><body>Check</body></html>")
                .build()
        )
        val goodPage = support.pageHtml(
            "<p>The browser rendered the harbour report after the security check passed.</p>"
        )
        val renderer = RecordingRenderer { RenderResult.Data(goodPage, finalUrl = it.url) }
        val fallbackEntry = ArticleSource(
            kind = ArticleAs.PAGE,
            fetch = Fetch(
                url = "$origin/story/{ref}",
                via = listOf(Via.HTTP, Via.BROWSER)
            )
        )
        val recipe = support.recipe(domains = listOf("localhost"), from = listOf(fallbackEntry))
        val fetcher = testFetcher(
            botChecks = BotChecks(title = listOf(RecipePattern("(?i)just a moment")))
        )
        val runner = support.runner(fetcher = fetcher, renderer = renderer)
        val storyUrl = "$origin/story/3"

        val fetched = runner.fetch(recipe, ArticleRef(url = storyUrl, ref = "3"), Lane.TAP)

        assertEquals(ArticleAs.PAGE, fetched.kind)
        assertEquals(1, server.requestCount)
        assertEquals(1, renderer.requests.size)
        assertTrue(renderer.requests.single().url.startsWith("$origin/story/3"))
        val processed = runner.process(recipe, fetched)
        assertTrue(processed is ArticleResult.Success)

        val secondServer = startServer()
        val secondOrigin = origin(secondServer)
        secondServer.enqueue(
            MockResponse.Builder()
                .code(404)
                .addHeader("Content-Type", "text/html; charset=utf-8")
                .body("<html><body>Missing</body></html>")
                .build()
        )
        val errorRenderer = RecordingRenderer { error("renderer should not run") }
        val errorEntry = ArticleSource(
            kind = ArticleAs.PAGE,
            fetch = Fetch(
                url = "$secondOrigin/story/{ref}",
                via = listOf(Via.HTTP, Via.BROWSER)
            )
        )
        val errorRunner = support.runner(
            fetcher = testFetcher(),
            renderer = errorRenderer
        )
        val failed = errorRunner.fetch(
            support.recipe(domains = listOf("localhost"), from = listOf(errorEntry)),
            ArticleRef(url = "$secondOrigin/story/4", ref = "4"),
            Lane.TAP
        )

        assertEquals(FailureKind.HTTP, failed.failure)
        assertEquals("status_404", failed.detail)
        assertTrue(errorRenderer.requests.isEmpty())
    }

    @Test
    fun `short wordpress body falls back to the web page`() = runTest {
        val shortBody = "notice " + "a".repeat(156)
        assertEquals(163, shortBody.codePointCount(0, shortBody.length))
        val wpJson = """{"title":{"rendered":"Short notice"},"content":{"rendered":"$shortBody"}}"""
        val page = support.pageHtml(
            "<p>The web page carries the full report about the harbour repairs " +
                "and ferry schedule.</p>"
        )
        val renderer = RecordingRenderer { request ->
            if (request.url.contains("/wp-json/")) {
                RenderResult.Data(wpJson, finalUrl = request.url)
            } else {
                RenderResult.Data(page, finalUrl = request.url)
            }
        }
        val jsonEntry = ArticleSource(
            kind = ArticleAs.JSON,
            fetch = Fetch(
                url = "https://www.sundayobserver.lk/wp-json/wp/v2/posts/{ref}",
                via = listOf(Via.BROWSER)
            ),
            body = Value.One(Extractor(json = "content.rendered")),
            title = Value.One(Extractor(json = "title.rendered"))
        )
        val pageEntry = ArticleSource(
            kind = ArticleAs.PAGE,
            fetch = Fetch(url = "{url}", via = listOf(Via.BROWSER))
        )
        val recipe = support.recipe(
            domains = listOf("sundayobserver.lk"),
            from = listOf(jsonEntry, pageEntry),
            image = ArticleImage(from = emptyList())
        )
        val runner = support.runner(renderer = renderer)
        val url = "https://www.sundayobserver.lk/news/123/story"

        val fetched = runner.fetch(recipe, ArticleRef(url = url, ref = "123"), Lane.TAP)

        assertEquals(ArticleAs.PAGE, fetched.kind)
        assertEquals(1, fetched.entryIndex)
        assertTrue(fetched.tried.contains("json:no_sentence"))
        assertFalse(fetched.tried.contains("json:short"))
        val result = runner.process(recipe, fetched)
        assertTrue(result is ArticleResult.Success)
        val success = result as ArticleResult.Success
        assertEquals(ArticleAs.PAGE, success.source)
        assertEquals("Invented report on the harbour", success.title)
    }
}
