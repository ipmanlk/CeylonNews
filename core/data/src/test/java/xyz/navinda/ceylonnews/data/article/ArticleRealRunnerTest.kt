package xyz.navinda.ceylonnews.data.article

import java.io.File
import java.math.BigInteger
import java.net.InetAddress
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
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.x509.X509V3CertificateGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.CatalogInstall
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.catalogRecipe
import xyz.navinda.ceylonnews.data.fetch.DatabaseDailyHistoryStore
import xyz.navinda.ceylonnews.data.fetch.DatabaseHostPauseStore
import xyz.navinda.ceylonnews.data.fetch.DatabaseRobotsStore
import xyz.navinda.ceylonnews.ingest.engine.RecipeArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RequestScheduler
import xyz.navinda.ceylonnews.ingest.net.RobotsPolicy
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Quality
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.recipe.Via
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

internal class ArticleRealRunnerTest : ArticleTestBase() {
    @Test
    fun recipeFixRepairsOpenSavedAndRecentArticlesOfflineWithTheRealRunner() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                requests += path
                return when (path) {
                    "/robots.txt" -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/plain; charset=utf-8")
                        .body("User-agent: *\nAllow: /\n")
                        .build()

                    "/open", "/saved", "/recent" -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html; charset=utf-8")
                        .body(pageHtml(path))
                        .build()

                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.useHttps(TestTls.serverSocketFactory)
        server.start()
        try {
            val origin = "https://ada.example:${server.port}"
            val v1 = realRecipe(".summary")
            val v2 = realRecipe(".full")
            val catalog = catalogStore(
                signedBundle(
                    version = 1,
                    recipe = v1,
                    hashes = catalogHashes(article = "article-1")
                )
            )
            catalog.load()
            val now = clock.nowMillis()
            val openRow = storeStory(
                "open-story",
                url = "$origin/open",
                sortAt = now - 3_000L
            )
            val savedRow = storeStory(
                "saved-story",
                url = "$origin/saved",
                saved = true,
                sortAt = now - 2_000L
            )
            val recentRow = storeStory(
                "recent-story",
                url = "$origin/recent",
                sortAt = now - 1_000L
            )
            val online = articleService(catalog, realRunner())
            for (row in listOf(openRow, savedRow, recentRow)) {
                val session = openArticle(online, row.articleId)
                val state = awaitState(session) {
                    it.hasContent && it.text?.contains("Summary sentence") == true
                }
                assertEquals(ArticleAs.PAGE, state.source)
                assertNull(state.failure)
                session.close()
            }
            for (row in listOf(openRow, savedRow, recentRow)) {
                val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
                assertTrue(body.text.orEmpty().contains("Summary sentence"))
                assertEquals("article-1", body.articleHash)
                val raw = checkNotNull(database.articleContentDao().rawFor(row.rowId))
                assertNotNull(online.rawCopies.load(raw))
                assertTrue(online.rawCopies.exists(raw.file))
            }
            val storyRequestsBefore = requests.count { it != "/robots.txt" }
            assertEquals(3, storyRequestsBefore)

            val install = catalog.install(
                signedBundle(
                    version = 2,
                    recipe = v2,
                    hashes = catalogHashes(article = "article-2")
                )
            )
            assertTrue(install is CatalogInstall.Activated)
            val offline = articleService(
                catalog = catalog,
                runner = realRunner(),
                network = { NetworkState.OFFLINE }
            )
            val opened = openArticle(offline, "open-story")
            val repairedOpen = awaitState(opened) {
                it.hasContent && it.text?.contains("Full paragraph one") == true
            }
            assertTrue(repairedOpen.text.orEmpty().contains("Full paragraph two"))
            assertTrue(!repairedOpen.text.orEmpty().contains("Summary sentence"))
            assertEquals(ArticleAs.PAGE, repairedOpen.source)
            assertNull(repairedOpen.failure)
            assertEquals(
                "article-2",
                database.articleContentDao().bodyFor(openRow.rowId)?.articleHash
            )

            val report = offline.reprocess()

            assertEquals(2, report.processed)
            assertEquals(2, report.repaired)
            assertEquals(0, report.failed)
            assertEquals(0, report.stale)
            assertEquals(0, report.skipped)
            for (row in listOf(savedRow, recentRow)) {
                val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
                assertTrue(body.text.orEmpty().contains("Full paragraph one"))
                assertTrue(body.text.orEmpty().contains("Full paragraph three"))
                assertTrue(!body.text.orEmpty().contains("Summary sentence"))
                assertEquals("article-2", body.articleHash)
            }
            assertEquals(1, database.savedArticleDao().count())
            assertEquals(storyRequestsBefore, requests.count { it != "/robots.txt" })
            opened.close()
        } finally {
            server.close()
        }
    }

    @Test
    fun realRunnerStoresAReducedPageThatKeepsBothSelectorsForOfflineRepair() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                requests += path
                return when (path) {
                    "/robots.txt" -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/plain; charset=utf-8")
                        .body("User-agent: *\nAllow: /\n")
                        .build()

                    "/story" -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html; charset=utf-8")
                        .body(pageHtml("/story"))
                        .build()

                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.useHttps(TestTls.serverSocketFactory)
        server.start()
        try {
            val origin = "https://ada.example:${server.port}"
            val v1 = realRecipe(".summary")
            val v2 = realRecipe(".full")
            val catalog = catalogStore(
                signedBundle(
                    version = 1,
                    recipe = v1,
                    hashes = catalogHashes(article = "article-1")
                )
            )
            catalog.load()
            val row = storeStory("story", url = "$origin/story")
            val service = articleService(catalog, realRunner())
            val first = openArticle(service, "story")
            val initial = awaitState(first) {
                it.hasContent && it.text?.contains("Summary sentence") == true
            }
            assertTrue(initial.text.orEmpty().startsWith("Summary sentence"))
            first.close()
            val rawEntity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
            val storedRaw = checkNotNull(service.rawCopies.load(rawEntity))
            assertTrue(storedRaw.content.orEmpty().contains("class=\"full\""))
            assertTrue(storedRaw.content.orEmpty().contains("class=\"summary\""))

            val install = catalog.install(
                signedBundle(
                    version = 2,
                    recipe = v2,
                    hashes = catalogHashes(article = "article-2")
                )
            )
            assertTrue(install is CatalogInstall.Activated)
            val second = openArticle(service, "story")

            val repaired = awaitState(second) {
                it.hasContent && it.text?.contains("Full paragraph one") == true
            }

            assertTrue(repaired.text.orEmpty().contains("Full paragraph two"))
            assertEquals("article-2", database.articleContentDao().bodyFor(row.rowId)?.articleHash)
            assertEquals(1, requests.count { it == "/story" })
        } finally {
            server.close()
        }
    }

    private fun realRecipe(selector: String): Recipe {
        val base = catalogRecipe()
        return base.copy(
            article = base.article.copy(
                from = listOf(
                    ArticleSource(
                        kind = ArticleAs.PAGE,
                        fetch = Fetch(url = "{url}", via = listOf(Via.HTTP))
                    )
                ),
                body = Value.One(Extractor(css = selector)),
                quality = Quality(
                    minChars = 30,
                    minCharsSelected = 15,
                    needsSentence = true
                )
            )
        )
    }

    private fun pageHtml(path: String): String {
        val tag = path.trimStart('/').ifBlank { "story" }
        return """
            <!doctype html>
            <html>
              <head>
                <meta charset="utf-8">
                <title>Real recipe story $tag</title>
                <meta property="og:title" content="Real recipe story $tag">
                <meta property="article:published_time" content="2026-12-26T05:30:00+05:30">
                <meta property="article:modified_time" content="2026-12-26T05:45:00+05:30">
              </head>
              <body>
                <article>
                  <h1>Real recipe story $tag</h1>
                  <div class="summary">
                    <p>Summary sentence for the $tag story that passes the recipe quality rules.</p>
                  </div>
                  <div class="full">
                    <p>Full paragraph one for the $tag story with more complete reporting and detail.</p>
                    <p>Full paragraph two for the $tag story adds context and background for readers.</p>
                    <p>Full paragraph three for the $tag story closes the report with the final facts.</p>
                  </div>
                </article>
              </body>
            </html>
        """.trimIndent()
    }

    private fun realRunner(): RecipeArticleRunner {
        val javaClock = NetworkClock(ARTICLE_NOW)
        val wait: suspend (Long) -> Unit = { millis -> javaClock.advance(millis) }
        val fetcher = HttpFetcher(
            baseClient = trustedClient(),
            clock = javaClock,
            wait = wait,
            scheduler = RequestScheduler(
                nowMillis = javaClock::nowMillis,
                wait = wait
            ),
            robotsPolicy = RobotsPolicy(
                store = DatabaseRobotsStore(database),
                clock = javaClock
            ),
            pauseStore = DatabaseHostPauseStore(database) { javaClock.instant() },
            historyStore = DatabaseDailyHistoryStore(database)
        )
        val english = WordTable.fromJson(File(wordsDirectory(), "en.json").readText())
        return RecipeArticleRunner(
            fetcher = fetcher,
            tables = mapOf("words-en" to english),
            english = english,
            clock = javaClock
        )
    }

    private class NetworkClock(start: Instant) : JavaClock() {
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

    private fun wordsDirectory(): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "sources/shared/words")
            if (File(candidate, "en.json").isFile) return candidate
            directory = directory.parentFile
        }
        error("The word tables were not found")
    }
}
