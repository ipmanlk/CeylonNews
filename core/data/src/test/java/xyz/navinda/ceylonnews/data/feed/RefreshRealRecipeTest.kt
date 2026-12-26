package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.math.BigInteger
import java.net.InetAddress
import java.net.URI
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Security
import java.security.cert.X509Certificate
import java.time.Clock as JavaClock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.x509.X509V3CertificateGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.CatalogInstall
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.fetch.DatabaseDailyHistoryStore
import xyz.navinda.ceylonnews.data.fetch.DatabaseHostPauseStore
import xyz.navinda.ceylonnews.data.fetch.DatabaseRobotsStore
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListDateFactory
import xyz.navinda.ceylonnews.ingest.engine.ListRunnerImpl
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.engine.list.ListDates
import xyz.navinda.ceylonnews.ingest.engine.time.DateReadContext
import xyz.navinda.ceylonnews.ingest.engine.time.DateReader
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RequestScheduler
import xyz.navinda.ceylonnews.ingest.net.RobotsPolicy
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.ImageSource
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson

/**
 * The refresh service against the real list runner and finished publisher recipes.
 * The mock server answers the addresses the rewritten recipes ask for, so the RSS
 * and JSON readers, the date rules, the fetcher and the saving path all run together.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class RefreshRealRecipeTest : FeedTestBase() {
    private val requests = mutableListOf<String>()

    @Test
    fun `the RSS recipe stores its finished list answer`() = runBlocking {
        val server = recipeServer()
        val recipe = loadedRecipe("lankadeepa-si", server)
        val origin = recipeOrigin(recipe, server)
        server.dispatcher = feedDispatcher(origin)
        val catalog = loadCatalog(
            recipe,
            tables = mapOf("si" to wordTableJson("si"))
        )
        val lists = listRunner()

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(2, report.stories)
        val stored = database.storedStories()
        assertTrue(stored.containsKey("$origin/news/1001-2026"))
        assertTrue(stored.containsKey("$origin/news/1002-2026"))
        assertEquals("Lanka one", stored["$origin/news/1001-2026"]?.title)
        assertEquals(
            TEST_NOW.minusSeconds(3600),
            stored["$origin/news/1001-2026"]?.sortAt?.let(Instant::ofEpochMilli)
        )
        val coverage = CoverageStore(database).loadList(TEST_PIPELINE, "latest")
        assertEquals(TEST_NOW, coverage.top?.newestAt)
        assertEquals(1, requests.count { it.contains("/rss/latest_news/1") })
        server.close()
    }

    @Test
    fun `the JSON recipe stores its finished list answer`() = runBlocking {
        val server = recipeServer()
        val recipe = loadedRecipe("economynext-en", server)
        val origin = recipeOrigin(recipe, server)
        server.dispatcher = feedDispatcher(origin)
        val catalog = loadCatalog(
            recipe,
            tables = mapOf("en" to wordTableJson("en"))
        )
        val lists = listRunner()

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(2, report.stories)
        val stored = database.storedStories()
        assertTrue(stored.containsKey("$origin/news/economy-one"))
        assertEquals("Economy one", stored["$origin/news/economy-one"]?.title)
        assertEquals(
            Instant.parse("2026-12-26T05:30:00Z"),
            stored["$origin/news/economy-one"]?.sortAt?.let(Instant::ofEpochMilli)
        )
        val coverage = CoverageStore(database).loadList(TEST_PIPELINE, "main")
        assertEquals(TEST_NOW, coverage.top?.newestAt)
        assertEquals(1, requests.count { it.contains("/wp-json/wp/v2/posts") })
        server.close()
    }

    @Test
    fun `a stored lead image fills the next refresh without opening the story page`() =
        runBlocking {
            val server = recipeServer()
            val recipe = loadedRecipe("mawrata-en", server)
            val origin = recipeOrigin(recipe, server)
            val pagePath = "/news/mawrata-one"
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request.url.toString()
                    return when (request.url.encodedPath) {
                        "/robots.txt" -> textAnswer("User-agent: *\nAllow: /\n")
                        "/feed/" -> xmlAnswer(mawrataFeed(origin))
                        pagePath -> htmlAnswer(mawrataPage(origin))
                        else -> MockResponse.Builder().code(404).build()
                    }
                }
            }
            val catalog = loadCatalog(
                recipe,
                tables = mapOf("en" to wordTableJson("en"))
            )
            val lists = listRunner()

            val first = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

            val url = "$origin$pagePath"
            val openedFirst = requests.count { it.contains(pagePath) }
            assertTrue(first.stories >= 1)
            assertTrue(openedFirst > 0)
            val storedFirst = checkNotNull(database.storedStories()[url])
            assertEquals("$origin/img/mawrata-one.jpg", storedFirst.imageUrl)

            service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

            assertEquals(openedFirst, requests.count { it.contains(pagePath) })
            val storedSecond = checkNotNull(database.storedStories()[url])
            assertEquals("$origin/img/mawrata-one.jpg", storedSecond.imageUrl)
            server.close()
        }

    @Test
    fun `a fixed article recipe clears page misses and the next refresh opens them`() =
        runBlocking {
            val server = recipeServer()
            val fixed = loadedRecipe("mawrata-en", server)
            val origin = recipeOrigin(fixed, server)
            val broken = fixed.copy(
                article = fixed.article.copy(
                    image = fixed.article.image.copy(
                        from = listOf(ImageSource.Given(Extractor(meta = "og:image")))
                    )
                )
            )
            val pagePaths = (1..3).map { "/news/mawrata-$it" }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request.url.toString()
                    val path = request.url.encodedPath
                    return when (path) {
                        "/robots.txt" -> textAnswer("User-agent: *\nAllow: /\n")

                        "/feed/" -> xmlAnswer(mawrataRepairFeed(origin))

                        in pagePaths -> {
                            val number = path.substringAfterLast('-').toInt()
                            htmlAnswer(mawrataRepairPage(origin, number))
                        }

                        else -> MockResponse.Builder().code(404).build()
                    }
                }
            }
            val tables = mapOf("en" to wordTableJson("en"))
            val catalog = loadCatalog(broken, tables = tables)
            val lists = listRunner()
            val pageOpens = { requests.count { url -> pagePaths.any { url.endsWith(it) } } }

            service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

            assertEquals(3, pageOpens())
            val attempted = database.fillAttemptDao().rowsForPipeline(TEST_PIPELINE)
            assertEquals(
                3,
                pagePaths.count { path -> attempted.any { it.key.endsWith(path) } }
            )
            assertTrue(attempted.all { it.attempts == 1 })
            assertTrue(attempted.all { it.lastAttemptAt == TEST_NOW.toEpochMilli() })
            val storedFirst = database.storedStories()
            assertEquals(3, storedFirst.size)
            assertTrue(storedFirst.values.all { it.imageUrl == null })

            service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

            assertEquals(3, pageOpens())
            assertEquals(
                CatalogInstall.Activated(2),
                catalog.install(
                    signedBundle(
                        2,
                        fixed,
                        hashes = catalogHashes(article = "article-2"),
                        tables = tables
                    )
                )
            )
            assertTrue(database.fillAttemptDao().rowsForPipeline(TEST_PIPELINE).isEmpty())

            service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

            assertEquals(6, pageOpens())
            val storedSecond = database.storedStories()
            assertEquals(3, storedSecond.size)
            for (number in 1..3) {
                val stored = checkNotNull(storedSecond["$origin/news/mawrata-$number"])
                assertEquals("$origin/img/mawrata-$number.jpg", stored.imageUrl)
            }
            server.close()
        }

    private fun mawrataRepairFeed(origin: String): String = """
        <rss><channel>
          <item>
            <title>Mawrata one</title>
            <link>$origin/news/mawrata-1</link>
            <description>First mawrata excerpt</description>
            <pubDate>Sat, 26 Dec 2026 05:30:00 GMT</pubDate>
          </item>
          <item>
            <title>Mawrata two</title>
            <link>$origin/news/mawrata-2</link>
            <description>Second mawrata excerpt</description>
            <pubDate>Sat, 26 Dec 2026 05:20:00 GMT</pubDate>
          </item>
          <item>
            <title>Mawrata three</title>
            <link>$origin/news/mawrata-3</link>
            <description>Third mawrata excerpt</description>
            <pubDate>Sat, 26 Dec 2026 05:10:00 GMT</pubDate>
          </item>
        </channel></rss>
    """.trimIndent()

    private fun mawrataRepairPage(origin: String, number: Int): String = """
        <html><head>
          <meta property="og:title" content="Mawrata $number">
          <meta name="twitter:image" content="$origin/img/mawrata-$number.jpg">
          <script type="application/ld+json">
            {"@type":"NewsArticle","datePublished":"2026-12-26T05:30:00Z"}
          </script>
        </head><body></body></html>
    """.trimIndent()

    private fun mawrataFeed(origin: String): String = """
        <rss><channel>
          <item>
            <title>Mawrata one</title>
            <link>$origin/news/mawrata-one</link>
            <description>First mawrata excerpt</description>
            <pubDate>Sat, 26 Dec 2026 05:30:00 GMT</pubDate>
          </item>
        </channel></rss>
    """.trimIndent()

    private fun mawrataPage(origin: String): String = """
        <html><head>
          <meta property="og:title" content="Mawrata one">
          <meta property="og:image" content="$origin/img/mawrata-one.jpg">
          <script type="application/ld+json">
            {"@type":"NewsArticle","datePublished":"2026-12-26T05:30:00Z"}
          </script>
        </head><body></body></html>
    """.trimIndent()

    private fun recipeServer(): MockWebServer {
        requests.clear()
        val server = MockWebServer()
        server.useHttps(TestTls.serverSocketFactory)
        server.start()
        return server
    }

    /**
     * The answers the rewritten recipes ask for. Every link points at the address the
     * publisher domain took on the mock server, so catalog rules and link rules agree.
     */
    private fun feedDispatcher(origin: String): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            requests += request.url.toString()
            return when {
                request.url.encodedPath == "/robots.txt" -> textAnswer("User-agent: *\nAllow: /\n")
                request.url.encodedPath == "/rss/latest_news/1" -> xmlAnswer(rssFeed(origin))
                request.url.encodedPath == "/wp-json/wp/v2/posts" -> jsonAnswer(jsonPosts(origin))
                else -> MockResponse.Builder().code(404).build()
            }
        }
    }

    private fun rssFeed(origin: String): String = """
        <rss><channel>
          <item>
            <title>Lanka one</title>
            <link>$origin/news/1001-2026</link>
            <description>First RSS excerpt</description>
            <pubDate>Sat, 26 Dec 2026 05:30:00 GMT</pubDate>
          </item>
          <item>
            <title>Lanka two</title>
            <link>$origin/news/1002-2026</link>
            <description>Second RSS excerpt</description>
            <pubDate>Sat, 26 Dec 2026 05:00:00 GMT</pubDate>
          </item>
        </channel></rss>
    """.trimIndent()

    private fun jsonPosts(origin: String): String = """
        [
          {
            "id": 11,
            "date_gmt": "2026-12-26T05:30:00",
            "link": "$origin/news/economy-one",
            "title": {"rendered": "Economy one"},
            "excerpt": {"rendered": "<p>First economy excerpt</p>"},
            "_embedded": {"wp:featuredmedia": [{"source_url": "$origin/img/one.jpg"}]}
          },
          {
            "id": 12,
            "date_gmt": "2026-12-26T05:00:00",
            "link": "$origin/news/economy-two",
            "title": {"rendered": "Economy two"},
            "excerpt": {"rendered": "<p>Second economy excerpt</p>"},
            "_embedded": {"wp:featuredmedia": [{"source_url": "$origin/img/two.jpg"}]}
          }
        ]
    """.trimIndent()

    private fun textAnswer(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "text/plain; charset=utf-8")
        .body(body)
        .build()

    private fun xmlAnswer(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/rss+xml; charset=utf-8")
        .body(body)
        .build()

    private fun jsonAnswer(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json; charset=utf-8")
        .body(body)
        .build()

    private fun htmlAnswer(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "text/html; charset=utf-8")
        .body(body)
        .build()

    private fun listRunner(): ListRunnerImpl = ListRunnerImpl(
        http = fetcher(),
        renderer = FailingRenderer,
        dates = listDates(),
        clock = JavaClock.fixed(TEST_NOW, ZoneOffset.UTC),
        lookup = DatabaseFillLookup(database)
    )

    private fun fetcher(): HttpFetcher {
        val now = HttpClock(TEST_NOW)
        val wait: suspend (Long) -> Unit = { millis -> now.advance(millis) }
        return HttpFetcher(
            baseClient = trustedClient(),
            clock = now,
            wait = wait,
            scheduler = RequestScheduler(nowMillis = now::nowMillis, wait = wait),
            robotsPolicy = RobotsPolicy(store = DatabaseRobotsStore(database), clock = now),
            pauseStore = DatabaseHostPauseStore(database) { now.instant() },
            historyStore = DatabaseDailyHistoryStore(database)
        )
    }

    private fun listDates(): ListDateFactory = ListDateFactory { recipe, now ->
        ListDates(
            DateReader(wordTable(recipe.words), wordTable("en")),
            DateReadContext(
                now = now,
                zone = runCatching { ZoneId.of(recipe.site.timezone) }.getOrDefault(ZoneOffset.UTC),
                dates = recipe.dates
            )
        )
    }

    private fun wordTable(language: String): WordTable =
        WordTable.fromJson(File(wordsDirectory(), "$language.json").readText())

    private fun wordTableJson(language: String): JsonObject =
        Json.Default.parseToJsonElement(File(wordsDirectory(), "$language.json").readText())
            .jsonObject

    private fun wordsDirectory(): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "sources/shared/words")
            if (File(candidate, "en.json").isFile) return candidate
            directory = directory.parentFile
        }
        error("The word tables were not found")
    }

    /** The recipe file, with every publisher address moved onto the mock server origin. */
    private fun loadedRecipe(name: String, server: MockWebServer): Recipe {
        val raw = File(recipesDirectory(), "$name.json").readText()
        val tree = Json.Default.parseToJsonElement(raw).jsonObject
        val site = tree["site"]!!.jsonObject
        val domains = site["domains"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val hosts = site["hosts"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val origin = recipeOrigin(server, domains.firstOrNull() ?: hosts.first())
        val origins = domains + hosts + domains.map { "www.$it" }
        var rewritten = raw
        origins.forEach { host ->
            rewritten = rewritten.replace("https://$host", origin)
            rewritten = rewritten.replace("http://$host", origin)
        }
        val recipe = RecipeJson.format.decodeFromString(Recipe.serializer(), rewritten)
        return recipe.copy(site = recipe.site.copy(hosts = null))
    }

    private fun recipeOrigin(recipe: Recipe, server: MockWebServer): String {
        val latest = recipe.latest as Listing.Own
        return recipeOrigin(server, URI(latest.fetch.url).host)
    }

    private fun recipeOrigin(server: MockWebServer, host: String): String =
        "https://$host:${server.port}"

    private fun recipesDirectory(): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "core/ingest/src/test/resources/recipes")
            if (File(candidate, "lankadeepa-si.json").isFile) return candidate
            directory = directory.parentFile
        }
        error("The recipe fixtures were not found")
    }

    private class HttpClock(start: Instant) : JavaClock() {
        private var current: Long = start.toEpochMilli()

        fun nowMillis(): Long = current

        fun advance(millis: Long) {
            current += millis
        }

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): JavaClock = this

        override fun instant(): Instant = Instant.ofEpochMilli(current)
    }

    private fun trustedClient(): OkHttpClient {
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(trustAllManager), SecureRandom())
        return OkHttpClient.Builder()
            .dns(LoopbackDns)
            .sslSocketFactory(context.socketFactory, trustAllManager)
            .hostnameVerifier { _, _ -> true }
            .build()
    }

    private object LoopbackDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            listOf(InetAddress.getByName("127.0.0.1"))
    }

    private val trustAllManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private object TestTls {
        @Suppress("DEPRECATION")
        val serverSocketFactory: SSLSocketFactory by lazy {
            if (Security.getProvider("BC") == null) {
                Security.addProvider(BouncyCastleProvider())
            }
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(2048)
            val keyPair = generator.generateKeyPair()
            val name = javax.security.auth.x500.X500Principal("CN=localhost")
            val certificateGenerator = X509V3CertificateGenerator()
            certificateGenerator.setSerialNumber(BigInteger.ONE)
            certificateGenerator.setIssuerDN(name)
            certificateGenerator.setSubjectDN(name)
            certificateGenerator.setNotBefore(Date(System.currentTimeMillis() - 3_600_000L))
            certificateGenerator.setNotAfter(Date(System.currentTimeMillis() + 86_400_000L * 30))
            certificateGenerator.setPublicKey(keyPair.public)
            certificateGenerator.setSignatureAlgorithm("SHA256withRSA")
            val certificate = certificateGenerator.generate(keyPair.private, "BC")
            val password = "test-password".toCharArray()
            val keyStore = KeyStore.getInstance("PKCS12")
            keyStore.load(null, null)
            keyStore.setKeyEntry("server", keyPair.private, password, arrayOf(certificate))
            val keyManagerFactory =
                KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            keyManagerFactory.init(keyStore, password)
            val context = SSLContext.getInstance("TLS")
            context.init(keyManagerFactory.keyManagers, null, SecureRandom())
            context.socketFactory
        }
    }
}

/** A renderer that refuses every page, because these recipes fetch over HTTP only. */
private object FailingRenderer : PageRenderer {
    override suspend fun render(request: RenderRequest): RenderResult =
        RenderResult.Failed(FailureKind.NETWORK, detail = "browser rendering is off")
}
