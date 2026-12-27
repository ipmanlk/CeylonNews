package xyz.navinda.ceylonnews.sources.tools

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.ListingTime
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/**
 * Runs the walk against a local server: a WordPress-style time list over five pages,
 * and a page list that repeats page 1.
 */
class RecipeCommandsWalkTest {
    @Test
    fun sitemapCursorLabelsKeepEachConsumedSliceDistinct() {
        val first = cursorLabel(Cursor.Segments("https://example.test/posts.xml", 50))
        val second = cursorLabel(Cursor.Segments("https://example.test/posts.xml", 100))

        assertTrue(first, first.endsWith("item 50"))
        assertTrue(second, second.endsWith("item 100"))
        assertFalse(first, first == second)
    }

    @Test
    fun wordpressWalkPassesOverFivePages() {
        val now = Instant.parse("2026-12-26T12:00:00Z")
        val posts = demoPosts(now, 400)
        LocalServer { exchange ->
            wordpress(exchange, posts)
        }.use { server ->
            val recipe = rewrite(
                "newswire-en.json",
                "https://www.newswire.lk",
                server.origin
            )
            val pipeline = pipeline(recipe, "local-wordpress")
            val output = ByteArrayOutputStream()
            val walk = WalkCommand(
                PipelineCatalog(sourcesDirectory()),
                PrintStream(output, true, Charsets.UTF_8)
            )
            val ok = runBlocking {
                walk.runPipeline(
                    pipeline,
                    pages = 5,
                    client = localClient(),
                    clock = Clock.fixed(now, ZoneOffset.UTC),
                    skipGaps = true
                )
            }
            val text = output.toString(Charsets.UTF_8)
            assertTrue(text, ok)
            assertTrue(text, text.contains("after 5 page(s)"))
            assertTrue(text, text.contains("dates (main): 100.0%"))
        }
    }

    @Test
    fun weeklyDateWalkDropsFirstRereadAndWalksOlderWeeks() {
        val now = Instant.parse("2026-12-26T10:00:00Z")
        LocalServer { exchange ->
            weeklyListing(exchange)
        }.use { server ->
            val base = rewrite(
                "sunday-times-en.json",
                "https://www.sundaytimes.lk",
                server.origin
            )
            val history = base.history as History.Pages
            val recipe = base.copy(history = history.copy(time = ListingTime.DAY))
            val pipeline = pipeline(recipe, "local-weekly-date")
            val output = ByteArrayOutputStream()
            val walk = WalkCommand(
                PipelineCatalog(sourcesDirectory()),
                PrintStream(output, true, Charsets.UTF_8)
            )
            val ok = runBlocking {
                walk.runPipeline(
                    pipeline,
                    pages = 3,
                    client = localClient(),
                    clock = Clock.fixed(now, ZoneOffset.UTC),
                    skipGaps = true
                )
            }
            val text = output.toString(Charsets.UTF_8)
            assertTrue(text, ok)
            assertFalse(text, text.contains("FAIL"))
            assertTrue(text, text.contains("app history (news): day 2026-12-20 gives range"))
            assertTrue(text, text.contains("after 3 page(s)"))
            assertTrue(text, text.contains("overlap (news): no page repeats another"))
        }
    }

    @Test
    fun listingThatRepeatsPageOneFails() {
        val now = Instant.parse("2026-12-26T10:00:00Z")
        val stories = pageOneStories()
        LocalServer { exchange ->
            listing(exchange, stories)
        }.use { server ->
            val recipe = rewrite(
                "virakesari-ta.json",
                "https://www.virakesari.lk",
                server.origin
            )
            val pipeline = pipeline(recipe, "local-listing")
            val output = ByteArrayOutputStream()
            val walk = WalkCommand(
                PipelineCatalog(sourcesDirectory()),
                PrintStream(output, true, Charsets.UTF_8)
            )
            val ok = runBlocking {
                walk.runPipeline(
                    pipeline,
                    pages = 3,
                    client = localClient(),
                    clock = Clock.fixed(now, ZoneOffset.UTC),
                    skipGaps = true
                )
            }
            val text = output.toString(Charsets.UTF_8)
            assertFalse(text, ok)
            assertTrue(text, text.contains("FAIL local-listing"))
            assertTrue(text, text.contains("page 2 repeats page 1"))
            assertTrue(text, text.contains("Story 1"))
        }
    }

    private fun pipeline(recipe: Recipe, id: String): ToolPipeline {
        val words = wordsDirectory()
        val english = loadWordTable(words.resolve("en.json"))
        val own = loadWordTable(words.resolve("${recipe.words}.json"))
        return ToolPipeline(
            id = id,
            sourceId = id,
            language = recipe.words,
            name = id,
            state = "on",
            reason = null,
            recipe = recipe,
            tableKey = recipe.words,
            words = own,
            english = english,
            needsBrowser = false
        )
    }

    private fun rewrite(name: String, host: String, origin: String): Recipe {
        val raw = recipeFile(name).readText(Charsets.UTF_8).replace(host, origin)
        val recipe = RecipeJson.format.decodeFromString(Recipe.serializer(), raw)
        return recipe.copy(
            site = recipe.site.copy(domains = listOf("127.0.0.1"), hosts = null)
        )
    }

    private fun recipeFile(name: String): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "core/ingest/src/test/resources/recipes/$name")
            if (candidate.isFile) return candidate
            directory = directory.parentFile
        }
        error("The test recipes were not found")
    }

    private fun sourcesDirectory(): File {
        val shared = File(requireNotNull(System.getProperty("authoringSourcesDirectory")))
        return shared.absoluteFile
    }

    private fun wordsDirectory(): File = sourcesDirectory().resolve("shared/words")

    private fun loadWordTable(file: File): WordTable =
        WordTable.fromJson(Json.Default.parseToJsonElement(file.readText(Charsets.UTF_8)))

    private fun localClient(): (Interceptor) -> OkHttpClient = { recorder ->
        OkHttpClient.Builder()
            .dns(Dns.SYSTEM)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .addInterceptor(recorder)
            .addInterceptor { chain ->
                val request = chain.request()
                val url = request.url
                if (url.host == "127.0.0.1" && url.isHttps) {
                    val plain = url.newBuilder().scheme("http").build()
                    chain.proceed(request.newBuilder().url(plain).build())
                } else {
                    chain.proceed(request)
                }
            }
            .build()
    }

    private fun wordpress(exchange: HttpExchange, posts: List<DemoPost>): Boolean {
        if (exchange.requestURI.path != "/wp-json/wp/v2/posts") return false
        val query = query(exchange)
        val before = query["before"]
        val perPage = query["per_page"]?.toIntOrNull() ?: 20
        val answer = posts.sortedByDescending { it.time }
            .filter { before == null || it.time < before }
            .take(perPage)
        val origin = originOf(exchange)
        val body = answer.joinToString(prefix = "[", postfix = "]") { post ->
            """{"id":${post.id},"date_gmt":"${post.time}",""" +
                """"link":"$origin/story/${post.id}/",""" +
                """"title":{"rendered":"${post.title}"},""" +
                """"excerpt":{"rendered":"Reporters in Colombo filed this account."}}"""
        }
        LocalServer.answer(exchange, 200, "application/json; charset=utf-8", body)
        return true
    }

    private fun weeklyListing(exchange: HttpExchange): Boolean {
        val match = Regex(
            "^/(\\d{6})/(news|columns|plus|sports|business-times)$"
        ).matchEntire(exchange.requestURI.path) ?: return false
        val code = match.groupValues[1]
        val section = match.groupValues[2]
        val origin = originOf(exchange)
        val items = (1..4).joinToString("\n") { index ->
            """<div class="post"><h2 class="entry_title">""" +
                """<a href="$origin/$code/$section/story-$code-$index.html">""" +
                """$section Story $code $index</a></h2>""" +
                """<p>Reporters in Colombo filed this account for $section.</p></div>"""
        }
        val body = """<html><body>$items</body></html>"""
        LocalServer.answer(exchange, 200, "text/html; charset=utf-8", body)
        return true
    }

    private fun listing(exchange: HttpExchange, stories: List<DemoStory>): Boolean {
        if (exchange.requestURI.path != "/category/local") return false
        val origin = originOf(exchange)
        val items = stories.joinToString("\n") { story ->
            """<a class="news-item" href="$origin/article/${story.id}">""" +
                """<h3 title="${story.title}">${story.title}</h3>""" +
                """<span class="news-date">${story.date}</span>""" +
                """<img src="$origin/image/${story.id}.jpg">""" +
                "</a>"
        }
        val body = """<html><body><div class="group-loc"><div class="three-grid">""" +
            items + "</div></div></body></html>"
        LocalServer.answer(exchange, 200, "text/html; charset=utf-8", body)
        return true
    }

    private fun query(exchange: HttpExchange): Map<String, String> {
        val raw = exchange.requestURI.rawQuery ?: return emptyMap()
        return raw.split('&').associate { part ->
            val pieces = part.split('=', limit = 2)
            URLDecoder.decode(pieces[0], "UTF-8") to
                URLDecoder.decode(pieces.getOrElse(1) { "" }, "UTF-8")
        }
    }

    private fun originOf(exchange: HttpExchange): String =
        "http://127.0.0.1:${exchange.localAddress.port}"

    private fun demoPosts(now: Instant, count: Int): List<DemoPost> {
        val format = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
            .withZone(ZoneOffset.UTC)
        return (1..count).map { index ->
            DemoPost(
                id = 1000 + index,
                time = format.format(now.minusSeconds(3600L * index)),
                title = "Story $index"
            )
        }
    }

    /** Page 1 stories at the same local hours on 25 and 26 December. */
    private fun pageOneStories(): List<DemoStory> {
        val times = listOf(
            "26 Dec, 2026 | 03:00 PM",
            "26 Dec, 2026 | 02:00 PM",
            "26 Dec, 2026 | 01:00 PM",
            "26 Dec, 2026 | 12:00 PM",
            "26 Dec, 2026 | 11:00 AM",
            "26 Dec, 2026 | 10:00 AM",
            "26 Dec, 2026 | 09:00 AM",
            "26 Dec, 2026 | 08:00 AM",
            "26 Dec, 2026 | 07:00 AM",
            "26 Dec, 2026 | 06:00 AM"
        )
        return times.mapIndexed { index, date ->
            DemoStory(
                id = index + 1,
                title = "Story ${index + 1}",
                date = date
            )
        }
    }

    private data class DemoPost(val id: Int, val time: String, val title: String)

    private data class DemoStory(val id: Int, val title: String, val date: String)

    /** A local HTTP server that answers robots and one content route. */
    private class LocalServer(private val route: (HttpExchange) -> Boolean) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val origin: String get() = "http://127.0.0.1:${server.address.port}"

        init {
            server.createContext("/") { exchange ->
                try {
                    if (exchange.requestURI.path == "/robots.txt") {
                        answer(exchange, 200, "text/plain", "User-agent: *\nAllow: /\n")
                    } else if (!route(exchange)) {
                        answer(exchange, 404, "text/plain", "not found\n")
                    }
                } catch (error: Exception) {
                    answer(exchange, 500, "text/plain", "error: ${error.message}\n")
                }
            }
            server.executor = Executors.newCachedThreadPool()
            server.start()
        }

        override fun close() {
            server.stop(0)
        }

        companion object {
            fun answer(exchange: HttpExchange, code: Int, type: String, body: String) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", type)
                exchange.sendResponseHeaders(code, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
    }
}
