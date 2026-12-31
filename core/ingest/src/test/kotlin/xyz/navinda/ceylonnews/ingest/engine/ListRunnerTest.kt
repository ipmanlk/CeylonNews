package xyz.navinda.ceylonnews.ingest.engine

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.list.LinkRules
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.net.MutableClock
import xyz.navinda.ceylonnews.ingest.net.testFetcher
import xyz.navinda.ceylonnews.ingest.recipe.Article
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleImage
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Browser
import xyz.navinda.ceylonnews.ingest.recipe.Card
import xyz.navinda.ceylonnews.ingest.recipe.Check
import xyz.navinda.ceylonnews.ingest.recipe.CheckField
import xyz.navinda.ceylonnews.ingest.recipe.Dates
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.FetchBody
import xyz.navinda.ceylonnews.ingest.recipe.Fill
import xyz.navinda.ceylonnews.ingest.recipe.FillField
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.HttpMethod
import xyz.navinda.ceylonnews.ingest.recipe.ImageSource
import xyz.navinda.ceylonnews.ingest.recipe.LatestList
import xyz.navinda.ceylonnews.ingest.recipe.LinkOp
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs
import xyz.navinda.ceylonnews.ingest.recipe.Prepare
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Replacement
import xyz.navinda.ceylonnews.ingest.recipe.Site
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.recipe.Via

class ListRunnerTest {
    private val servers = mutableListOf<MockWebServer>()

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.close() } }
    }

    private fun start(dispatcher: Dispatcher): MockWebServer {
        val server = MockWebServer()
        server.dispatcher = dispatcher
        server.useHttps(xyz.navinda.ceylonnews.ingest.net.TestTls.serverSocketFactory)
        server.start()
        servers += server
        return server
    }

    private fun origin(server: MockWebServer): String =
        server.url("").toString().removeSuffix("/")

    private fun recipe(
        site: Site = Site(domains = listOf("localhost")),
        latest: Listing,
        history: History = History.Missing("none"),
        card: Card = Card(),
        article: Article = Article()
    ): Recipe = Recipe(
        site = site,
        dates = Dates(),
        words = "en",
        browser = Browser(),
        latest = latest,
        history = history,
        card = card,
        article = article
    )

    private fun jsonList(server: MockWebServer, path: String = "/list"): Listing.Own =
        Listing.Own(
            fetch = Fetch(url = server.url(path).toString()),
            parse = Parse(
                kind = ParseAs.JSON,
                items = "[*]",
                url = Value.One(Extractor(json = "link")),
                title = Value.One(Extractor(json = "title"))
            )
        )

    private fun htmlList(
        server: MockWebServer,
        path: String = "/list",
        time: Value? = null
    ): Listing.Own = Listing.Own(
        fetch = Fetch(url = server.url(path).toString()),
        parse = Parse(
            kind = ParseAs.HTML,
            items = "div.story",
            url = Value.One(Extractor(css = "a", attr = "href")),
            title = Value.One(Extractor(css = "a")),
            time = time
        )
    )

    @Test
    fun `link rules run in written order and tracking is removed`() {
        val site = Site(
            domains = listOf("example.test"),
            hostAliases = mapOf("old.example.test" to "example.test")
        )
        val base = "https://example.test/list".toHttpUrlOrNull()
        val raw = "https://old.example.test/legacy/one?utm_source=x&fbclid=y&keepme=1"
            .toHttpUrlOrNull()
        assertNotNull(base)
        assertNotNull(raw)
        val absolute = LinkRules.absolute(raw.toString(), base!!, site)
        assertNotNull(absolute)

        val ordered = LinkRules.apply(
            absolute!!,
            site,
            listOf(
                LinkOp(replace = listOf(Replacement(RecipePattern("/legacy/"), "/story/"))),
                LinkOp(keep = RecipePattern("/story/")),
                LinkOp(stripParams = listOf("keepme"))
            )
        )

        assertEquals("https://example.test/story/one", ordered.toString())
        assertNull(
            LinkRules.apply(
                absolute,
                site,
                listOf(
                    LinkOp(keep = RecipePattern("/story/")),
                    LinkOp(replace = listOf(Replacement(RecipePattern("/legacy/"), "/story/")))
                )
            )
        )
    }

    @Test
    fun `a url key without www and a publisher id under another slug share keys`() {
        val site = Site(
            domains = listOf("example.test"),
            identity = listOf(RecipePattern("story/(\\d+)"))
        )
        val plain = "https://example.test/story/123/hello".toHttpUrlOrNull()
        val www = "https://www.example.test/story/123/hello".toHttpUrlOrNull()
        val other = "https://example.test/story/123/other-slug".toHttpUrlOrNull()
        assertNotNull(plain)
        assertNotNull(www)
        assertNotNull(other)

        val plainKeys = LinkRules.keys(plain!!, site)
        val wwwKeys = LinkRules.keys(www!!, site)
        val otherKeys = LinkRules.keys(other!!, site)

        assertEquals(LinkRules.urlKey(plain), LinkRules.urlKey(www))
        assertTrue(LinkRules.urlKey(plain) != LinkRules.urlKey(other))
        assertEquals(
            listOf("123", "123", "123"),
            listOf(plainKeys, wwwKeys, otherKeys).map { keys ->
                keys.first { it.kind == ArticleKeyKind.PUBLISHER }.value
            }
        )
    }

    @Test
    fun `one story at three addresses stays one item`() = runBlocking {
        val answer = """
            <html><body>
              <div class="story"><a href="/story/123/hello">One</a></div>
              <div class="story"><a href="https://www.example.test/story/123/hello">Two</a></div>
              <div class="story"><a href="https://example.test/story/123/other-slug">Three</a></div>
            </body></html>
        """.trimIndent()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.url.encodedPath == "/list") {
                    htmlAnswer(answer)
                } else {
                    MockResponse.Builder().code(404).build()
                }
        })
        val site = Site(
            domains = listOf("localhost", "example.test"),
            identity = listOf(RecipePattern("story/(\\d+)"))
        )
        val recipe = recipe(site = site, latest = htmlList(server))
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val result = runner.latest(recipe, "source", lane = Lane.BACKGROUND)

        assertTrue(result is ListResult.Page)
        val page = result as ListResult.Page
        assertEquals(1, page.items.size)
        assertEquals("One", page.items.single().titleRaw)
        assertEquals(
            "123",
            page.items.single().keys.first { it.kind == ArticleKeyKind.PUBLISHER }.value
        )
    }

    @Test
    fun `checks remember a failed card with its reason`() = runBlocking {
        val answer = """
            [ {"link":"/story/ok","title":"Good story","type":"post"},
              {"link":"/story/not-found","title":"Page not found","type":"post"},
              {"link":"/story/ad","title":"A real title","type":"advert"} ]
        """.trimIndent()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                jsonAnswer(answer)
        })
        val checks = listOf(
            Check(field = CheckField.TITLE, notContains = "Page not found"),
            Check(value = Value.One(Extractor(json = "type")), notEquals = "advert")
        )
        val latest = Listing.Own(
            fetch = Fetch(url = server.url("/list").toString()),
            parse = jsonList(server).parse,
            checks = checks
        )
        val recipe = recipe(latest = latest)
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val page = runner.latest(recipe, "source", lane = Lane.BACKGROUND) as ListResult.Page

        assertEquals(3, page.items.size)
        assertNull(page.items[0].rejected)
        assertEquals("check:title:not_contains", page.items[1].rejected)
        assertEquals("check:value:not_equals", page.items[2].rejected)
    }

    @Test
    fun `fill from a page reads title time and image and keeps at most ten pages`() = runBlocking {
        val storyLinks = (1..11).joinToString("\n") { number ->
            "<div class=\"story\"><a href=\"/story/$number\">Story $number</a></div>"
        }
        val listAnswer = "<html><body>$storyLinks</body></html>"
        val seen = mutableListOf<RecordedRequest>()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val path = request.url.encodedPath
                if (path == "/list") return htmlAnswer(listAnswer)
                val number = path.substringAfterLast('/')
                if (number == "3") return MockResponse.Builder().code(404).build()
                return htmlAnswer(
                    """
                    <html><head>
                      <meta property="og:title" content="Page $number">
                      <meta property="og:image" content="https://example.test/img/$number.jpg">
                      <script type="application/ld+json">
                        {"@type":"NewsArticle","datePublished":"2026-12-04T05:00:00Z"}
                      </script>
                    </head><body></body></html>
                    """.trimIndent(),
                    headers = mapOf(
                        "Date" to httpDate(Instant.parse("2026-12-04T10:00:00Z"))
                    )
                )
            }
        })
        val article = Article(
            from = listOf(
                ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}"))
            ),
            title = Value.One(Extractor(meta = "og:title")),
            published = Value.One(Extractor(ld = "datePublished")),
            image = ArticleImage(from = listOf(ImageSource.Given(Extractor(meta = "og:image"))))
        )
        val latest = htmlList(server).copy(
            parse = htmlList(server).parse.copy(title = null),
            fill = listOf(
                Fill.FromPage(
                    fields = listOf(FillField.TITLE, FillField.TIME, FillField.IMAGE),
                    max = 10
                )
            )
        )
        val recipe = recipe(latest = latest, article = article)
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val page = runner.latest(recipe, "source", lane = Lane.BACKGROUND) as ListResult.Page

        assertEquals(11, page.items.size)
        assertEquals(11, seen.size)
        assertEquals(9, page.items.count { it.rawArticle != null })
        assertEquals(9, page.items.count { it.title.startsWith("Page ") })
        assertNotNull(page.items[0].time)
        assertNotNull(page.items[0].image)
        assertEquals(
            Instant.parse("2026-12-04T10:00:00Z"),
            page.items[0].rawArticle?.answerNow
        )
        assertEquals("gone", page.items[2].rejected)
        assertTrue(page.items[2].title.isEmpty())
        assertFalse(page.items[2].filled)
        assertNull(page.items[2].rawArticle)
        assertNull(page.items[10].rejected)
        assertTrue(page.items[10].title.isEmpty())
        assertFalse(page.items[10].filled)
    }

    @Test
    fun `fill from a listing matches by story key`() = runBlocking {
        val main = """
            [ {"link":"/story/one","title":"One"},
              {"link":"/story/two","title":"Two"} ]
        """.trimIndent()
        val images = """
            <html><body>
              <div class="card">
                <a href="/story/one?utm_source=fill">One</a>
                <img src="/img/one.jpg">
              </div>
            </body></html>
        """.trimIndent()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.url.encodedPath) {
                    "/main" -> jsonAnswer(main)
                    "/images" -> htmlAnswer(images)
                    else -> MockResponse.Builder().code(404).build()
                }
        })
        val fill = Fill.FromListing(
            fields = listOf(FillField.IMAGE),
            fetch = Fetch(url = server.url("/images").toString()),
            parse = Parse(
                kind = ParseAs.HTML,
                items = "div.card",
                url = Value.One(Extractor(css = "a", attr = "href")),
                image = Value.One(Extractor(css = "img", attr = "src"))
            )
        )
        val latest = jsonList(server, "/main").copy(fill = listOf(fill))
        val recipe = recipe(latest = latest)
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val page = runner.latest(recipe, "source", lane = Lane.BACKGROUND) as ListResult.Page

        assertEquals(2, page.items.size)
        assertEquals("${origin(server)}/img/one.jpg", page.items[0].image?.url)
        assertNull(page.items[1].image)
    }

    @Test
    fun `a listing fill is not downloaded when every story has its fields`() = runBlocking {
        val seen = mutableListOf<String>()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request.url.encodedPath
                return jsonAnswer("""[{"link":"/story/1","title":"One"}]""")
            }
        })
        val other = jsonList(server, "/other")
        val latest = jsonList(server).copy(
            fill = listOf(Fill.FromListing(listOf(FillField.TITLE), other.fetch, other.parse))
        )

        val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)

        val result = listRunner(fetcher(clock)).latest(
            recipe(latest = latest),
            "source",
            lane = Lane.BACKGROUND
        )

        assertEquals("One", (result as ListResult.Page).items.single().title)
        assertFalse(seen.contains("/other"))
    }

    @Test
    fun `prepare captures a value once and expands the list request`() = runBlocking {
        val requests = mutableListOf<RecordedRequest>()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when (request.url.encodedPath) {
                    "/session" -> htmlAnswer(
                        "<html><head><meta name=\"csrf\" content=\"token-123\"></head></html>"
                    )

                    "/list" -> jsonAnswer(
                        """[{"link":"/story/one","title":"One"}]"""
                    )

                    else -> MockResponse.Builder().code(404).build()
                }
            }
        })
        val prepare = Prepare(
            fetch = Fetch(url = server.url("/session").toString()),
            take = mapOf("token" to Value.One(Extractor(meta = "csrf")))
        )
        val fetch = Fetch(
            url = "${origin(server)}/list?token={token}",
            prepare = prepare
        )
        val latest = Listing.Own(fetch = fetch, parse = jsonList(server).parse)
        val recipe = recipe(latest = latest)
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val first = runner.latest(recipe, "source", lane = Lane.BACKGROUND) as ListResult.Page
        assertEquals(1, first.items.size)
        assertEquals(2, requests.size)
        assertEquals("token-123", requests[1].url.queryParameter("token"))

        val second = runner.latest(recipe, "source", lane = Lane.BACKGROUND) as ListResult.Page
        assertEquals(1, second.items.size)
        assertEquals(3, requests.size)
        assertEquals(1, requests.count { it.url.encodedPath == "/session" })
    }

    @Test
    fun `a page request carries a POST body and already known values`() = runBlocking {
        val requests = mutableListOf<RecordedRequest>()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return jsonAnswer("""[{"link":"/story/one","title":"One"}]""")
            }
        })
        val body = buildJsonObject {
            put("limit", JsonPrimitive(1))
            put("startAt", JsonPrimitive("{before}"))
        }
        val fetch = Fetch(
            url = server.url("/query").toString(),
            method = HttpMethod.POST,
            body = FetchBody.Json(body)
        )
        val parse = Parse(
            kind = ParseAs.JSON,
            items = "[*]",
            url = Value.One(Extractor(json = "link")),
            title = Value.One(Extractor(json = "title"))
        )
        val recipe = recipe(
            latest = Listing.Own(fetch = Fetch(url = server.url("/list").toString()), parse = parse)
        )
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val result = runner.page(
            ListPageRequest(
                recipe = recipe,
                sourceId = "source",
                fetch = fetch,
                parse = parse,
                lane = Lane.SCROLL,
                values = mapOf("before" to "2026-12-04T10:00:00Z")
            )
        )

        assertTrue(result is ListResult.Page)
        assertEquals(1, (result as ListResult.Page).items.size)
        assertEquals("POST", requests.single().method)
        assertTrue(requests.single().body!!.utf8().contains("2026-12-04T10:00:00Z"))
    }

    @Test
    fun `a bot check falls back to the browser only in the foreground`() = runBlocking {
        val botPage = "<html><head><title>Just a moment</title></head><body></body></html>"
        val normalPage =
            "<html><body><div class=\"story\"><a href=\"/story/ok\">Good</a></div></body></html>"
        val browserPage = "<html><body><div class=\"story\">" +
            "<a href=\"/story/browser\">Browser</a></div></body></html>"
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.url.encodedPath) {
                    "/bot" -> htmlAnswer(botPage)
                    else -> htmlAnswer(normalPage)
                }
        })
        val renderer = RecordingRenderer { RenderResult.Data(browserPage) }
        val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)
        val http = testFetcher(
            clock = MutableClock(clock.millis()),
            botChecks = BotChecks(title = listOf(RecipePattern("Just a moment")))
        )
        val runner = listRunner(http, renderer, clock)
        val parse = htmlList(server, "/normal").parse

        val normal = Listing.Own(
            fetch = Fetch(
                url = server.url("/normal").toString(),
                via = listOf(Via.HTTP, Via.BROWSER)
            ),
            parse = parse
        )
        val normalResult = runner.latest(
            recipe(latest = normal),
            "source",
            validators = null,
            lane = Lane.TAP,
            listId = null
        )
        assertTrue(normalResult is ListResult.Page)
        assertTrue(renderer.requests.isEmpty())

        val bot = Listing.Own(
            fetch = Fetch(url = server.url("/bot").toString(), via = listOf(Via.HTTP, Via.BROWSER)),
            parse = parse
        )
        val botResult = runner.latest(
            recipe(latest = bot),
            "source",
            validators = null,
            lane = Lane.TAP,
            listId = null
        )
        assertTrue(botResult is ListResult.Page)
        assertEquals(1, renderer.requests.size)
        assertEquals(Lane.TAP, renderer.requests.single().lane)

        val background = runner.latest(
            recipe(latest = bot),
            "source",
            validators = null,
            lane = Lane.BACKGROUND,
            listId = null
        )
        assertEquals(FailureKind.NEEDS_FOREGROUND, (background as ListResult.Failed).kind)
        assertEquals(1, renderer.requests.size)

        val refresh = runner.latest(
            recipe(latest = bot),
            "source",
            validators = null,
            lane = Lane.REFRESH,
            listId = null
        )
        assertTrue(refresh is ListResult.Page)
        assertEquals(2, renderer.requests.size)
        assertEquals(Lane.REFRESH, renderer.requests.last().lane)
    }

    @Test
    fun `an empty latest answer is no items`() = runBlocking {
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = jsonAnswer("[]")
        })
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val result = runner.latest(
            recipe(latest = jsonList(server)),
            "source",
            lane = Lane.BACKGROUND
        )

        assertEquals(FailureKind.NO_ITEMS, (result as ListResult.Failed).kind)
    }

    @Test
    fun `latest sends validators and a 304 keeps them`() = runBlocking {
        val seen = mutableListOf<String?>()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request.headers["If-None-Match"]
                return MockResponse.Builder().code(304).build()
            }
        })
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val result = runner.latest(
            recipe(latest = jsonList(server)),
            "source",
            validators = Validators(etag = "abc"),
            lane = Lane.BACKGROUND,
            listId = null
        )

        assertEquals(ListResult.NotModified, result)
        assertEquals(listOf("abc"), seen)
    }

    @Test
    fun `each named list uses its own variables and reports its id`() = runBlocking {
        val seen = mutableListOf<String>()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request.url.encodedPath
                val title = request.url.encodedPath.removePrefix("/").removeSuffix("/list")
                return jsonAnswer("""[{"link":"/story/one","title":"$title story"}]""")
            }
        })
        val latest = Listing.Own(
            fetch = Fetch(url = "${origin(server)}/{{cat}}/list"),
            parse = jsonList(server).parse,
            lists = listOf(
                LatestList(id = "main", vars = mapOf("cat" to "news")),
                LatestList(id = "sports", vars = mapOf("cat" to "sports"))
            )
        )
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val sports = runner.latest(
            recipe(latest = latest),
            "source",
            validators = null,
            lane = Lane.BACKGROUND,
            listId = "sports"
        ) as ListResult.Page
        assertEquals("sports", sports.listId)
        assertEquals("sports story", sports.items.single().titleRaw)

        val main = runner.latest(
            recipe(latest = latest),
            "source",
            validators = null,
            lane = Lane.BACKGROUND,
            listId = null
        ) as ListResult.Page
        assertEquals("main", main.listId)
        assertEquals("news story", main.items.single().titleRaw)
        assertEquals(listOf("/sports/list", "/news/list"), seen)
    }

    @Test
    fun `relative times use the answer's own date header`() = runBlocking {
        val answer = """
            <html><body>
              <div class="story">
                <a href="/story/one">One</a><span class="when">2 hours ago</span>
              </div>
            </body></html>
        """.trimIndent()
        val first = htmlAnswer(
            answer,
            headers = mapOf("Date" to httpDate(Instant.parse("2026-12-04T10:00:00Z")))
        )
        val second = htmlAnswer(
            answer,
            headers = mapOf("Date" to httpDate(Instant.parse("2026-12-05T10:00:00Z")))
        )
        val server = MockWebServer()
        server.useHttps(xyz.navinda.ceylonnews.ingest.net.TestTls.serverSocketFactory)
        server.enqueue(first)
        server.enqueue(second)
        server.start()
        servers += server
        val clock = Clock.fixed(Instant.parse("2023-01-01T00:00:00Z"), ZoneOffset.UTC)
        val runner = listRunner(fetcher(clock))
        val latest = htmlList(server, time = Value.One(Extractor(css = "span.when")))
        val recipe = recipe(latest = latest)

        val one = runner.latest(recipe, "source", lane = Lane.BACKGROUND) as ListResult.Page
        val two = runner.latest(recipe, "source", lane = Lane.BACKGROUND) as ListResult.Page

        assertEquals(Instant.parse("2026-12-04T07:30:00Z"), one.items.single().time?.at)
        assertEquals(Instant.parse("2026-12-05T07:30:00Z"), two.items.single().time?.at)
        assertEquals(Instant.parse("2026-12-04T10:00:00Z"), one.answerNow)
        assertEquals(Instant.parse("2026-12-05T10:00:00Z"), two.answerNow)
    }

    @Test
    fun `a fill step that finds no title rejects the item`() = runBlocking {
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.url.encodedPath) {
                    "/list" -> htmlAnswer(
                        "<html><body><div class=\"story\"><a href=\"/story/one\"></a></div></body></html>"
                    )

                    else -> htmlAnswer("<html><head></head><body></body></html>")
                }
        })
        val article = Article(
            from = listOf(
                ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}"))
            ),
            title = Value.One(Extractor(meta = "og:title"))
        )
        val latest = htmlList(server).copy(
            parse = htmlList(server).parse.copy(title = null),
            fill = listOf(Fill.FromPage(fields = listOf(FillField.TITLE), max = 1))
        )
        val recipe = recipe(latest = latest, article = article)
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val page = runner.latest(recipe, "source", lane = Lane.BACKGROUND) as ListResult.Page

        assertEquals("no_title", page.items.single().rejected)
        assertFalse(page.items.single().filled)
        assertNotNull(page.items.single().rawArticle)
    }

    @Test
    fun `checks keep their reason and do not spend a fill download`() = runBlocking {
        val answer = """
            [ {"link":"/story/one","title":"Advert"},
              {"link":"/story/two"},
              {"link":"/story/three"} ]
        """.trimIndent()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.url.encodedPath) {
                    "/list" -> jsonAnswer(answer)

                    else -> htmlAnswer(
                        """
                        <html><head>
                          <meta property="og:title"
                            content="Page ${request.url.encodedPath.substringAfterLast('/')}">
                        </head><body></body></html>
                        """.trimIndent()
                    )
                }
        })
        val article = Article(
            from = listOf(
                ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}"))
            ),
            title = Value.One(Extractor(meta = "og:title"))
        )
        val latest = Listing.Own(
            fetch = Fetch(url = server.url("/list").toString()),
            parse = jsonList(server).parse,
            checks = listOf(Check(field = CheckField.TITLE, notContains = "Advert")),
            fill = listOf(Fill.FromPage(fields = listOf(FillField.TITLE), max = 1))
        )
        val recipe = recipe(latest = latest, article = article)
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val page = runner.latest(recipe, "source", lane = Lane.BACKGROUND) as ListResult.Page

        assertEquals(3, page.items.size)
        assertEquals("check:title:not_contains", page.items[0].rejected)
        assertNull(page.items[0].rawArticle)
        assertEquals("Advert", page.items[0].title)
        assertEquals("Page two", page.items[1].title)
        assertNotNull(page.items[1].rawArticle)
        assertNull(page.items[2].rejected)
        assertTrue(page.items[2].title.isEmpty())
        assertFalse(page.items[2].filled)
    }

    @Test
    fun `raw card text stays raw while the title and excerpt are tidied`() = runBlocking {
        val answer = """
            [ {"link":"/story/one","title":"Story one - 1,000 views",
              "excerpt":"<p>Raw excerpt</p>"} ]
        """.trimIndent()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = jsonAnswer(answer)
        })
        val parse = jsonList(server).parse.copy(
            excerpt = Value.One(Extractor(json = "excerpt"))
        )
        val latest = Listing.Own(
            fetch = Fetch(url = server.url("/list").toString()),
            parse = parse
        )
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val page = runner.latest(recipe(latest = latest), "source", lane = Lane.BACKGROUND)
            as ListResult.Page

        assertEquals("Story one - 1,000 views", page.items.single().titleRaw)
        assertEquals("Story one", page.items.single().title)
        assertEquals("<p>Raw excerpt</p>", page.items.single().excerptRaw)
        assertEquals("Raw excerpt", page.items.single().excerpt)
    }

    @Test
    fun `a stale prepared token is dropped and retried once`() = runBlocking {
        val requests = mutableListOf<RecordedRequest>()
        var sessions = 0
        var accepted = false
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when (request.url.encodedPath) {
                    "/session" -> {
                        sessions++
                        htmlAnswer(
                            "<html><head><meta name=\"csrf\" content=\"token-$sessions\">" +
                                "</head></html>"
                        )
                    }

                    "/list" -> {
                        val token = request.url.queryParameter("token")
                        if (token == "token-1" && accepted) {
                            MockResponse.Builder().code(401).build()
                        } else {
                            if (token == "token-1") accepted = true
                            jsonAnswer("""[{"link":"/story/one","title":"One"}]""")
                        }
                    }

                    else -> MockResponse.Builder().code(404).build()
                }
            }
        })
        val prepare = Prepare(
            fetch = Fetch(url = server.url("/session").toString()),
            take = mapOf("token" to Value.One(Extractor(meta = "csrf")))
        )
        val fetch = Fetch(
            url = "${origin(server)}/list?token={token}",
            prepare = prepare
        )
        val latest = Listing.Own(fetch = fetch, parse = jsonList(server).parse)
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        val first = runner.latest(recipe(latest = latest), "source", lane = Lane.BACKGROUND)
        val second = runner.latest(recipe(latest = latest), "source", lane = Lane.BACKGROUND)

        assertTrue(first is ListResult.Page)
        assertTrue(second is ListResult.Page)
        assertEquals(2, sessions)
        assertEquals(
            listOf("token-1", "token-1", "token-2"),
            requests.filter { it.url.encodedPath == "/list" }
                .map { it.url.queryParameter("token") }
        )
    }

    @Test
    fun `the prepare cache keeps only a bounded number of values`() = runBlocking {
        val sessions = mutableListOf<String>()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                sessions += request.url.encodedPath
                return when {
                    request.url.encodedPath.startsWith("/session/") -> htmlAnswer(
                        "<html><head><meta name=\"csrf\" content=\"token" +
                            request.url.encodedPath.substringAfterLast('/') + "\">" +
                            "</head></html>"
                    )

                    else -> jsonAnswer("""[{"link":"/story/one","title":"One"}]""")
                }
            }
        })
        val prepare = Prepare(
            fetch = Fetch(url = "${origin(server)}/session/{n}"),
            take = mapOf("token" to Value.One(Extractor(meta = "csrf")))
        )
        val parse = jsonList(server).parse
        val recipe = recipe(
            latest = Listing.Own(
                fetch = Fetch(url = server.url("/list").toString()),
                parse = parse
            )
        )
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )

        (1..70).forEach { number ->
            runner.page(
                ListPageRequest(
                    recipe = recipe,
                    sourceId = "source",
                    fetch = Fetch(
                        url = "${origin(server)}/list?token={token}",
                        prepare = prepare
                    ),
                    parse = parse,
                    lane = Lane.BACKGROUND,
                    values = mapOf("n" to number.toString())
                )
            )
        }
        runner.page(
            ListPageRequest(
                recipe = recipe,
                sourceId = "source",
                fetch = Fetch(
                    url = "${origin(server)}/list?token={token}",
                    prepare = prepare
                ),
                parse = parse,
                lane = Lane.BACKGROUND,
                values = mapOf("n" to "1")
            )
        )

        assertEquals(2, sessions.count { it == "/session/1" })
    }

    @Test
    fun `a sitemap index gives its child sitemaps to the older-page walker`() = runBlocking {
        val index = """
            <sitemapindex>
              <sitemap><loc>/one.xml</loc></sitemap>
              <sitemap><loc>/two.xml</loc></sitemap>
            </sitemapindex>
        """.trimIndent()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = xmlAnswer(index)
        })
        val runner = listRunner(
            fetcher(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC))
        )
        val recipe = recipe(
            latest = Listing.Own(
                fetch = Fetch(url = server.url("/list").toString()),
                parse = jsonList(server).parse
            )
        )

        val result = runner.page(
            ListPageRequest(
                recipe = recipe,
                sourceId = "source",
                fetch = Fetch(url = server.url("/sitemap.xml").toString()),
                parse = Parse(kind = ParseAs.SITEMAP),
                lane = Lane.SCROLL,
                listId = "sitemaps"
            )
        )

        assertTrue(result is ListResult.Page)
        val page = result as ListResult.Page
        assertTrue(page.items.isEmpty())
        assertEquals(
            listOf("${origin(server)}/one.xml", "${origin(server)}/two.xml"),
            page.sitemap
        )
        assertEquals("sitemaps", page.listId)
    }

    @Test
    fun `page fill opens five missing stories each refresh and stops after they are remembered`() =
        runBlocking {
            val listAnswer = (1..20).joinToString(",", "[", "]") { number ->
                """{"link":"/story/$number","title":"Story $number"}"""
            }
            val pagesSeen = mutableListOf<String>()
            val server = start(object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    if (path == "/list") return jsonAnswer(listAnswer)
                    pagesSeen += path
                    return htmlAnswer("<html><head></head><body>No picture</body></html>")
                }
            })
            val article = Article(
                from = listOf(
                    ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}"))
                ),
                image = ArticleImage(
                    from = listOf(ImageSource.Given(Extractor(meta = "og:image")))
                )
            )
            val latest = jsonList(server).copy(
                fill = listOf(
                    Fill.FromPage(fields = listOf(FillField.IMAGE), max = 5)
                )
            )
            val recipe = recipe(latest = latest, article = article)
            val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)
            val lookup = FakeFillLookup()
            val runner = listRunner(fetcher(clock), clock = clock, lookup = lookup)
            val opened = mutableListOf<Int>()

            repeat(5) {
                pagesSeen.clear()
                val page = runner.latest(
                    recipe,
                    "source",
                    lane = Lane.BACKGROUND,
                    pipelineId = "pipe/en"
                ) as ListResult.Page
                assertEquals(20, page.items.size)
                opened += pagesSeen.size
            }

            assertEquals(listOf(5, 5, 5, 5, 0), opened)
            assertEquals(20, lookup.recorded.size)
        }

    @Test
    fun `stored fields fill missing values without opening a page and listed text wins`() =
        runBlocking {
            val listAnswer = """
                [ {"link":"/story/one"},
                  {"link":"/story/two","title":"New listed title"} ]
            """.trimIndent()
            val pagesSeen = mutableListOf<String>()
            val server = start(object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    if (path == "/list") return jsonAnswer(listAnswer)
                    pagesSeen += path
                    return htmlAnswer("<html><body>page</body></html>")
                }
            })
            val base = origin(server)
            val article = Article(
                from = listOf(
                    ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}"))
                ),
                title = Value.One(Extractor(meta = "og:title")),
                published = Value.One(Extractor(ld = "datePublished")),
                image = ArticleImage(
                    from = listOf(ImageSource.Given(Extractor(meta = "og:image")))
                )
            )
            val latest = jsonList(server).copy(
                fill = listOf(
                    Fill.FromPage(
                        fields = listOf(FillField.TITLE, FillField.TIME, FillField.IMAGE),
                        max = 5
                    )
                )
            )
            val recipe = recipe(latest = latest, article = article)
            val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)
            val lookup = FakeFillLookup(
                mapOf(
                    "pipe/en" to listOf(
                        StoredFill(
                            keys = listOf(ArticleKey("$base/story/one")),
                            title = "Stored one",
                            titleRaw = "Stored one raw",
                            time = ParsedTime(
                                at = Instant.parse("2026-12-04T04:00:00Z"),
                                precision = TimePrecision.HOUR,
                                source = TimeSource.PAGE,
                                confidence = 80
                            ),
                            image = ImageRef("$base/img/one.jpg", width = 640, height = 480)
                        ),
                        StoredFill(
                            keys = listOf(ArticleKey("$base/story/two")),
                            title = "Old stored title",
                            time = ParsedTime(
                                at = Instant.parse("2026-12-04T03:00:00Z"),
                                precision = TimePrecision.DAY,
                                source = TimeSource.META,
                                confidence = 70
                            ),
                            image = ImageRef("$base/img/two.jpg")
                        )
                    )
                )
            )
            val runner = listRunner(fetcher(clock), clock = clock, lookup = lookup)

            val page = runner.latest(
                recipe,
                "source",
                lane = Lane.BACKGROUND,
                pipelineId = "pipe/en"
            ) as ListResult.Page

            assertTrue(pagesSeen.isEmpty())
            assertEquals(2, page.items.size)
            val first = page.items[0]
            assertEquals("Stored one", first.title)
            assertEquals("Stored one raw", first.titleRaw)
            assertEquals(Instant.parse("2026-12-04T04:00:00Z"), first.time?.at)
            assertEquals(TimePrecision.HOUR, first.time?.precision)
            assertEquals("$base/img/one.jpg", first.image?.url)
            assertEquals(640, first.image?.width)
            assertTrue(first.filled)
            assertNull(first.rawArticle)
            val second = page.items[1]
            assertEquals("New listed title", second.title)
            assertEquals("$base/story/two", second.url)
            assertEquals(Instant.parse("2026-12-04T03:00:00Z"), second.time?.at)
            assertEquals(TimePrecision.DAY, second.time?.precision)
            assertEquals("$base/img/two.jpg", second.image?.url)
        }

    @Test
    fun `a story whose page gave no picture is not opened again the next time`() =
        runBlocking {
            val pagesSeen = mutableListOf<String>()
            val server = start(object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    if (path == "/list") {
                        return jsonAnswer("""[{"link":"/story/1","title":"One"}]""")
                    }
                    pagesSeen += path
                    return htmlAnswer("<html><head></head><body>No picture</body></html>")
                }
            })
            val article = Article(
                from = listOf(
                    ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}"))
                ),
                image = ArticleImage(
                    from = listOf(ImageSource.Given(Extractor(meta = "og:image")))
                )
            )
            val latest = jsonList(server).copy(
                fill = listOf(Fill.FromPage(fields = listOf(FillField.IMAGE), max = 5))
            )
            val recipe = recipe(latest = latest, article = article)
            val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)
            val lookup = FakeFillLookup()
            val runner = listRunner(fetcher(clock), clock = clock, lookup = lookup)

            val first = runner.latest(
                recipe,
                "source",
                lane = Lane.BACKGROUND,
                pipelineId = "pipe/en"
            ) as ListResult.Page
            assertEquals(1, pagesSeen.size)
            assertNull(first.items.single().image)
            assertNull(first.items.single().rejected)
            assertTrue(first.items.single().filled)

            pagesSeen.clear()
            runner.latest(recipe, "source", lane = Lane.BACKGROUND, pipelineId = "pipe/en")

            assertTrue(pagesSeen.isEmpty())
            assertEquals(
                1,
                lookup.attemptCount("pipe/en", ArticleKey("${origin(server)}/story/1"))
            )
        }

    @Test
    fun `a page without a value is retried after a week and at most three times`() =
        runBlocking {
            val pagesSeen = mutableListOf<String>()
            val server = start(object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    if (path == "/list") {
                        return jsonAnswer("""[{"link":"/story/1","title":"One"}]""")
                    }
                    pagesSeen += path
                    return htmlAnswer("<html><head></head><body>No picture</body></html>")
                }
            })
            val article = Article(
                from = listOf(
                    ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}"))
                ),
                image = ArticleImage(
                    from = listOf(ImageSource.Given(Extractor(meta = "og:image")))
                )
            )
            val latest = jsonList(server).copy(
                fill = listOf(Fill.FromPage(fields = listOf(FillField.IMAGE), max = 5))
            )
            val recipe = recipe(latest = latest, article = article)
            val clock = MutableJavaClock(Instant.parse("2026-12-04T12:00:00Z"))
            val lookup = FakeFillLookup()
            val runner = listRunner(fetcher(clock), clock = clock, lookup = lookup)

            suspend fun refresh() {
                runner.latest(recipe, "source", lane = Lane.BACKGROUND, pipelineId = "pipe/en")
            }

            refresh()
            assertEquals(1, pagesSeen.size)
            clock.advanceMillis(Duration.ofDays(1).toMillis())
            refresh()
            assertEquals(1, pagesSeen.size)
            clock.advanceMillis(Duration.ofDays(6).toMillis())
            refresh()
            assertEquals(2, pagesSeen.size)
            clock.advanceMillis(Duration.ofDays(7).toMillis())
            refresh()
            assertEquals(3, pagesSeen.size)
            clock.advanceMillis(Duration.ofDays(7).toMillis())
            refresh()
            assertEquals(3, pagesSeen.size)
            assertEquals(
                3,
                lookup.attemptCount("pipe/en", ArticleKey("${origin(server)}/story/1"))
            )
        }

    @Test
    fun `a failed page is tried again on the next refresh`() = runBlocking {
        val pagesSeen = mutableListOf<String>()
        var failPage = true
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                if (path == "/list") {
                    return jsonAnswer("""[{"link":"/story/1","title":"One"}]""")
                }
                pagesSeen += path
                if (failPage) return MockResponse.Builder().code(500).build()
                return htmlAnswer(
                    """
                    <html><head>
                      <meta property="og:image" content="https://example.test/img/1.jpg">
                    </head><body></body></html>
                    """.trimIndent()
                )
            }
        })
        val article = Article(
            from = listOf(
                ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}"))
            ),
            image = ArticleImage(
                from = listOf(ImageSource.Given(Extractor(meta = "og:image")))
            )
        )
        val latest = jsonList(server).copy(
            fill = listOf(Fill.FromPage(fields = listOf(FillField.IMAGE), max = 5))
        )
        val recipe = recipe(latest = latest, article = article)
        val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)
        val lookup = FakeFillLookup()
        val runner = listRunner(fetcher(clock), clock = clock, lookup = lookup)

        val first = runner.latest(
            recipe,
            "source",
            lane = Lane.BACKGROUND,
            pipelineId = "pipe/en"
        ) as ListResult.Page
        assertNull(first.items.single().image)
        assertTrue(lookup.recorded.isEmpty())
        val before = pagesSeen.size

        failPage = false
        val second = runner.latest(
            recipe,
            "source",
            lane = Lane.BACKGROUND,
            pipelineId = "pipe/en"
        ) as ListResult.Page
        assertTrue(pagesSeen.size > before)
        assertEquals("https://example.test/img/1.jpg", second.items.single().image?.url)
        assertTrue(lookup.recorded.isEmpty())
    }

    @Test
    fun `a future last attempt is due now and still stops at three attempts`() = runBlocking {
        val pagesSeen = mutableListOf<String>()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                if (path == "/list") {
                    return jsonAnswer("""[{"link":"/story/1","title":"One"}]""")
                }
                pagesSeen += path
                return htmlAnswer("<html><head></head><body>No picture</body></html>")
            }
        })
        val article = Article(
            from = listOf(
                ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}"))
            ),
            image = ArticleImage(
                from = listOf(ImageSource.Given(Extractor(meta = "og:image")))
            )
        )
        val latest = jsonList(server).copy(
            fill = listOf(Fill.FromPage(fields = listOf(FillField.IMAGE), max = 5))
        )
        val recipe = recipe(latest = latest, article = article)
        val now = Instant.parse("2026-12-04T12:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val key = ArticleKey("${origin(server)}/story/1")
        val lookup = FakeFillLookup(
            mapOf(
                "pipe/en" to listOf(
                    StoredFill(
                        keys = listOf(key),
                        attempts = 1,
                        lastAttemptAt = now.plus(Duration.ofDays(30))
                    )
                )
            )
        )
        val runner = listRunner(fetcher(clock), clock = clock, lookup = lookup)
        lookup.recordAttempt("pipe/en", listOf(key), now.plus(Duration.ofDays(30)))

        val opened = mutableListOf<Int>()
        repeat(4) {
            pagesSeen.clear()
            runner.latest(recipe, "source", lane = Lane.BACKGROUND, pipelineId = "pipe/en")
            opened += pagesSeen.size
        }

        assertEquals(listOf(1, 1, 0, 0), opened)
        assertEquals(3, lookup.attemptCount("pipe/en", key))
    }

    @Test
    fun `the newest missing story is filled before an older one when max is one`() =
        runBlocking {
            val pagesSeen = mutableListOf<String>()
            val server = start(object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    if (path == "/list") {
                        return jsonAnswer(
                            """
                            [ {"link":"/story/1","title":"One"},
                              {"link":"/story/2","title":"Two"} ]
                            """.trimIndent()
                        )
                    }
                    pagesSeen += path
                    val number = path.substringAfterLast('/')
                    return htmlAnswer(
                        """
                        <html><head>
                          <meta property="og:image" content="https://example.test/img/$number.jpg">
                        </head><body></body></html>
                        """.trimIndent()
                    )
                }
            })
            val article = Article(
                from = listOf(
                    ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}"))
                ),
                image = ArticleImage(
                    from = listOf(ImageSource.Given(Extractor(meta = "og:image")))
                )
            )
            val latest = jsonList(server).copy(
                fill = listOf(Fill.FromPage(fields = listOf(FillField.IMAGE), max = 1))
            )
            val recipe = recipe(latest = latest, article = article)
            val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)
            val runner = listRunner(fetcher(clock), clock = clock, lookup = FakeFillLookup())

            val page = runner.latest(
                recipe,
                "source",
                lane = Lane.BACKGROUND,
                pipelineId = "pipe/en"
            ) as ListResult.Page

            assertEquals(listOf("/story/1"), pagesSeen)
            assertEquals("https://example.test/img/1.jpg", page.items[0].image?.url)
            assertNull(page.items[1].image)
            assertEquals(2, page.items.size)
        }

    @Test
    fun `the previous dated issue fills from stored fields of its pipeline`() = runBlocking {
        val paths = mutableListOf<String>()
        val server = start(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                paths += path
                return when (path) {
                    "/261129/news" -> MockResponse.Builder().code(404).build()

                    "/261122/news" -> htmlAnswer(
                        """
                        <html><body>
                          <div class="post">
                            <h2 class="entry_title">
                              <a href="/261122/news/story-12345.html">Sunday story</a>
                            </h2>
                            <p>Teaser</p>
                          </div>
                        </body></html>
                        """.trimIndent()
                    )

                    else -> MockResponse.Builder().code(404).build()
                }
            }
        })
        val origin = origin(server)
        val base = loadedRecipe("sunday-times-en", origin)
        val pages = base.history as History.Pages
        val recipe = base.copy(
            history = pages.copy(
                fill = listOf(Fill.FromPage(fields = listOf(FillField.IMAGE), max = 5))
            )
        )
        val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)
        val storyUrl = "$origin/261122/news/story-12345.html"
        val lookup = FakeFillLookup(
            mapOf(
                "pipe/en" to listOf(
                    StoredFill(
                        keys = listOf(ArticleKey(storyUrl)),
                        image = ImageRef("https://img.example/stored.jpg")
                    )
                )
            )
        )
        val runner = listRunner(fetcher(clock), clock = clock, lookup = lookup)

        val page = runner.latest(
            recipe,
            "sunday-times",
            lane = Lane.BACKGROUND,
            pipelineId = "pipe/en"
        ) as ListResult.Page

        assertEquals(listOf("/261129/news", "/261122/news"), paths)
        assertEquals(1, page.items.size)
        assertEquals("https://img.example/stored.jpg", page.items.single().image?.url)
    }
}
