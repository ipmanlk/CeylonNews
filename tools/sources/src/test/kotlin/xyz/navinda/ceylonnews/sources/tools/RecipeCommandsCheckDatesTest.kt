package xyz.navinda.ceylonnews.sources.tools

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live check and the nightly judgement for a dated source with missing issues. */
class RecipeCommandsCheckDatesTest {
    private val now: Instant = Instant.parse("2026-12-27T01:00:00Z")

    @Test
    fun `a dated source with no issue in either period fails both checks`() {
        val report = check(emptyDates = setOf("261227", "261220"))

        assertFalse(report.ok)
        assertTrue(report.failures.toString(), report.failures.isNotEmpty())
        val nightly = assessLine(report, PipelineNightlyState(), now)
        assertTrue(nightly.problems.toString(), nightly.problems.isNotEmpty())
        assertTrue(nightly.hardFailure)
    }

    @Test
    fun `a dated source with only the current issue missing passes both checks`() {
        val report = check(emptyDates = setOf("261227"))

        assertTrue(report.ok)
        assertEquals(emptyList<String>(), report.failures)
        assertTrue(report.latest.all { it.items > 0 })
        assertTrue(report.latest.all { it.previousIssue })
        val nightly = assessLine(report, PipelineNightlyState(), now)
        assertTrue(nightly.problems.toString(), nightly.problems.isEmpty())
    }

    private fun check(emptyDates: Set<String>): CheckLine {
        val directory = Files.createTempDirectory("sources-check-dates").toFile()
        val sources = TestSources.withPublishers("sunday-times")
        LocalDates(emptyDates).use { server ->
            pointAt(server, sources)
            val reportFile = File(directory, "report.jsonl")
            val output = ByteArrayOutputStream()
            val ok = runBlocking {
                CheckCommand(
                    PipelineCatalog(sources),
                    reportFile,
                    PrintStream(output, true, Charsets.UTF_8)
                ).run(
                    ids = listOf("sunday-times/en"),
                    client = localClient(),
                    clock = Clock.fixed(now, ZoneOffset.UTC)
                )
            }
            val lines = readCheckLines(reportFile, Json { ignoreUnknownKeys = true })
            return checkNotNull(lines.singleOrNull()) {
                "No report line after check result $ok: ${output.toString(Charsets.UTF_8)}"
            }
        }
    }

    private fun pointAt(server: LocalDates, sources: File) {
        val file = sources.resolve("publishers/sunday-times.json")
        val document = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val site = document.getValue("site").jsonObject
        val updated = JsonObject(
            document + mapOf(
                "homepage" to JsonPrimitive(server.origin),
                "site" to JsonObject(
                    site + mapOf("domains" to JsonArray(listOf(JsonPrimitive("127.0.0.1"))))
                )
            )
        )
        file.writeText(
            Json.encodeToString(JsonElement.serializer(), updated) + "\n",
            Charsets.UTF_8
        )
    }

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

    /** A publisher of one weekly issue: absent dates answer an empty page. */
    private class LocalDates(private val emptyDates: Set<String>) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val origin: String get() = "http://127.0.0.1:${server.address.port}"

        init {
            server.createContext("/") { exchange ->
                try {
                    route(exchange)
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

        private fun route(exchange: HttpExchange) {
            val path = exchange.requestURI.path
            when {
                path == "/robots.txt" ->
                    answer(exchange, 200, "text/plain", "User-agent: *\nAllow: /\n")

                path.matchDateIssue() != null -> issuePage(exchange, path)

                path.contains("/story-") -> article(exchange)

                else -> answer(exchange, 404, "text/plain", "not found\n")
            }
        }

        private fun issuePage(exchange: HttpExchange, path: String) {
            val code = path.substringAfter('/').substringBefore('/')
            if (code in emptyDates) {
                answer(exchange, 200, "text/html; charset=utf-8", "<html><body></body></html>")
                return
            }
            val section = path.substringAfter('/').substringAfter('/')
            val items = (1..2).joinToString("\n") { index ->
                """<div class="post"><h2 class="entry_title">""" +
                    """<a href="$origin/$code/$section/story-$code-$index.html">""" +
                    """$section story $index</a></h2>""" +
                    """<p>Reporters in Colombo filed this account for $section.</p></div>"""
            }
            answer(exchange, 200, "text/html; charset=utf-8", "<html><body>$items</body></html>")
        }

        private fun article(exchange: HttpExchange) {
            val body = """
                <html><head><title>A story from the paper</title></head><body>
                  <div id="content">
                    <p>Officials in Colombo described the decision after a long meeting.
                    The plan takes effect next month and will be reviewed later.</p>
                    <p>Opposition members asked for more details before the vote.</p>
                  </div>
                </body></html>
            """.trimIndent()
            answer(exchange, 200, "text/html; charset=utf-8", body)
        }

        private fun String.matchDateIssue(): MatchResult? = Regex(
            "^/(\\d{6})/(news|columns|plus|sports|business-times)$"
        ).matchEntire(this)

        private fun answer(exchange: HttpExchange, code: Int, type: String, body: String) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", type)
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }
}
