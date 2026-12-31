package xyz.navinda.ceylonnews.sources.tools

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ARTICLE_PHRASE =
    "This sentence is only inside the article body and never in nightly files."

/** A fake publisher over local HTTP and a clock moving through simulated nights. */
class NightlyIntegrationTest {
    @Test
    fun breakingARecipeAlertsAfterTwoNightsAndRecoversAfterTheFix() {
        val directory = Files.createTempDirectory("nightly-test").toFile()
        val sources = TestSources.withPublishers("newswire", "news-lk")
        keepBrowserPipelineOnly(sources.resolve("publishers/news-lk.json"))
        LocalWordpress().use { server ->
            pointPublisherAt(server, sources)
            val reports = File(directory, "reports").apply { mkdirs() }
            val stateFile = File(directory, "state.json")
            File(reports, "2026-01-01.jsonl").writeText("old\n", Charsets.UTF_8)
            File(reports, "leave-me.jsonl").writeText("not date\n", Charsets.UTF_8)
            val messages = File(directory, "alerts.txt")
            val script = alertScript(directory, messages)
            val outputBytes = ByteArrayOutputStream()
            val out = PrintStream(outputBytes, true, StandardCharsets.UTF_8)
            val catalog = PipelineCatalog(sources)
            val client = localClient()
            fun runNight(day: String): Boolean {
                val now = Instant.parse("${day}T01:00:00Z")
                server.posts = postsFor(now)
                return runBlocking {
                    NightlyCommand(catalog, reports, stateFile, out).run(
                        client = client,
                        clock = Clock.fixed(now, ZoneOffset.UTC),
                        sendAlert = AlertCommand(out, command = script.absolutePath)::send
                    )
                }
            }
            assertTrue(runNight("2026-12-26"))
            assertTrue(alertsText(messages).isEmpty())
            assertFalse(File(reports, "2026-01-01.jsonl").exists())
            assertTrue(File(reports, "leave-me.jsonl").exists())

            val template = sources.resolve("shared/templates/wordpress.json")
            val original = template.readText(Charsets.UTF_8)
            breakLatestSelector(template)
            assertFalse(runNight("2026-12-27"))
            assertTrue(alertsText(messages).isEmpty())
            assertFalse(runNight("2026-12-28"))
            val badAlerts = alertsText(messages).lines().filter { it.isNotBlank() }
            assertEquals(1, badAlerts.size)
            val alert = badAlerts.single()
            assertTrue(alert, alert.contains("newswire/en"))
            assertTrue(alert, alert.contains("latest"))
            assertTrue(alert, alert.contains("make sources-try ID=newswire/en"))
            assertFalse(alert.contains("\n"))
            assertFalse(runNight("2026-12-29"))
            assertEquals(
                1,
                alertsText(messages).lines().count { it.isNotBlank() }
            )

            template.writeText(original, Charsets.UTF_8)
            assertTrue(runNight("2026-12-30"))
            val afterFix = alertsText(messages).lines().filter { it.isNotBlank() }
            assertEquals(2, afterFix.size)
            assertTrue(afterFix[1], afterFix[1].contains("newswire/en recovered"))
            assertTrue(
                afterFix[1],
                afterFix[1].contains("make sources-check ID=newswire/en")
            )
            assertTrue(runNight("2026-12-31"))
            assertEquals(
                2,
                alertsText(messages).lines().count { it.isNotBlank() }
            )

            val badReport = File(reports, "2026-12-29.jsonl")
                .readLines(Charsets.UTF_8)
                .single { it.contains("\"newswire/en\"") }
            val badJson = NightlyReportJson.parseToJsonElement(badReport).jsonObject
            val badProblems = badJson.getValue("nightly_problems")
                .jsonArray.map { it.jsonPrimitive.content }
            assertTrue(badProblems.toString(), badProblems.isNotEmpty())
            val cleanLine = File(reports, "2026-12-31.jsonl")
                .readLines(Charsets.UTF_8)
                .first { it.contains("\"newswire/en\"") }
            val cleanJson = NightlyReportJson.parseToJsonElement(cleanLine).jsonObject
            val cleanLatest = cleanJson.getValue("latest").jsonArray.first().jsonObject
            assertTrue(cleanLatest.containsKey("dates"))
            assertTrue(cleanLatest.containsKey("images"))
            assertTrue(cleanLatest.containsKey("newest_at"))
            assertTrue(cleanLatest.containsKey("story_gap_minutes"))
            assertTrue(cleanLatest.containsKey("order_minutes"))
            assertTrue(cleanJson.getValue("nightly_problems").jsonArray.isEmpty())
            val stored = (
                reports.listFiles()?.filter { it.isFile }
                    ?.joinToString("\n") { it.readText(Charsets.UTF_8) }.orEmpty()
                ) +
                stateFile.readText(Charsets.UTF_8)
            assertFalse(stored.contains(ARTICLE_PHRASE))
            val state = NightlyStateJson.decodeFromString(
                NightlyState.serializer(),
                stateFile.readText(Charsets.UTF_8)
            )
            assertTrue(state.pipelines.containsKey("newswire/en"))
            assertFalse(state.pipelines.containsKey("news-lk/en"))
            val output = outputBytes.toString(StandardCharsets.UTF_8)
            assertTrue(output, output.contains("skips 1 browser pipeline(s)"))
            assertEquals(
                6,
                reports.listFiles()
                    ?.count { Regex("\\d{4}-\\d{2}-\\d{2}\\.jsonl").matches(it.name) }
            )
        }
    }

    @Test
    fun lastingImageDropBecomesUsualAfterSevenNights() {
        val directory = Files.createTempDirectory("nightly-accept").toFile()
        val sources = TestSources.withPublishers("newswire", "news-lk")
        keepBrowserPipelineOnly(sources.resolve("publishers/news-lk.json"))
        LocalWordpress().use { server ->
            pointPublisherAt(server, sources)
            val reports = File(directory, "reports").apply { mkdirs() }
            val stateFile = File(directory, "state.json")
            val messages = File(directory, "alerts.txt")
            val script = alertScript(directory, messages)
            val outputBytes = ByteArrayOutputStream()
            val out = PrintStream(outputBytes, true, StandardCharsets.UTF_8)
            val catalog = PipelineCatalog(sources)
            val client = localClient()
            fun runNight(day: String): Boolean {
                val now = Instant.parse("${day}T01:00:00Z")
                server.posts = postsFor(now)
                return runBlocking {
                    NightlyCommand(catalog, reports, stateFile, out).run(
                        client = client,
                        clock = Clock.fixed(now, ZoneOffset.UTC),
                        sendAlert = AlertCommand(out, command = script.absolutePath)::send
                    )
                }
            }
            assertTrue(runNight("2026-12-01"))
            assertTrue(alertsText(messages).isEmpty())
            server.withImages = false
            assertFalse(runNight("2026-12-02"))
            assertTrue(alertsText(messages).isEmpty())
            assertFalse(runNight("2026-12-03"))
            val alertsBefore = alertsText(messages).lines().filter { it.isNotBlank() }
            assertEquals(1, alertsBefore.size)
            assertTrue(alertsBefore.single(), alertsBefore.single().contains("fewer images"))
            for (day in listOf(
                "2026-12-04",
                "2026-12-05",
                "2026-12-06",
                "2026-12-07",
                "2026-12-08",
                "2026-12-09"
            )) {
                assertFalse(day, runNight(day))
                assertEquals(
                    1,
                    alertsText(messages).lines().count { it.isNotBlank() }
                )
            }
            assertTrue(runNight("2026-12-10"))
            val alertsAfter = alertsText(messages).lines().filter { it.isNotBlank() }
            assertEquals(1, alertsAfter.size)
            val output = outputBytes.toString(StandardCharsets.UTF_8)
            assertTrue(
                output,
                output.contains(
                    "Ceylon News nightly check: newswire/en accepted new usual values " +
                        "for fewer images after 7 nights."
                )
            )
            val acceptedLine = File(reports, "2026-12-10.jsonl")
                .readLines(Charsets.UTF_8)
                .single { it.contains("\"newswire/en\"") }
            val acceptedJson = NightlyReportJson.parseToJsonElement(acceptedLine).jsonObject
            assertTrue(acceptedJson.getValue("nightly_problems").jsonArray.isEmpty())
            val state = NightlyStateJson.decodeFromString(
                NightlyState.serializer(),
                stateFile.readText(Charsets.UTF_8)
            )
            val saved = state.pipelines.getValue("newswire/en")
            assertEquals(7, saved.samples.size)
            assertTrue(saved.samples.all { it.imageShare == 0.0 })
            assertFalse(saved.alerted)
        }
    }

    @Test
    fun partialArticleFailureStaysInReportWithoutNightlyProblem() {
        val directory = Files.createTempDirectory("nightly-article").toFile()
        val sources = TestSources.withPublishers("newswire", "news-lk")
        keepBrowserPipelineOnly(sources.resolve("publishers/news-lk.json"))
        LocalWordpress().use { server ->
            pointPublisherAt(server, sources)
            val reports = File(directory, "reports").apply { mkdirs() }
            val stateFile = File(directory, "state.json")
            val messages = File(directory, "alerts.txt")
            val script = alertScript(directory, messages)
            val outputBytes = ByteArrayOutputStream()
            val out = PrintStream(outputBytes, true, StandardCharsets.UTF_8)
            val catalog = PipelineCatalog(sources)
            val client = localClient()
            fun runNight(day: String): Boolean {
                val now = Instant.parse("${day}T01:00:00Z")
                server.posts = postsFor(now)
                return runBlocking {
                    NightlyCommand(catalog, reports, stateFile, out).run(
                        client = client,
                        clock = Clock.fixed(now, ZoneOffset.UTC),
                        sendAlert = AlertCommand(out, command = script.absolutePath)::send
                    )
                }
            }
            server.failArticleIds = setOf(102)
            assertTrue(runNight("2026-12-01"))
            assertTrue(runNight("2026-12-02"))
            assertTrue(alertsText(messages).isEmpty())
            val toleratedLine = File(reports, "2026-12-02.jsonl")
                .readLines(Charsets.UTF_8)
                .single { it.contains("\"newswire/en\"") }
            val toleratedJson = NightlyReportJson.parseToJsonElement(toleratedLine).jsonObject
            assertFalse(toleratedJson.getValue("ok").jsonPrimitive.content.toBoolean())
            assertTrue(
                toleratedJson.getValue("articles").jsonArray.any { article ->
                    !article.jsonObject.getValue("ok").jsonPrimitive.content.toBoolean()
                }
            )
            assertTrue(
                toleratedJson.getValue("failures").jsonArray.isNotEmpty()
            )
            assertTrue(toleratedJson.getValue("nightly_problems").jsonArray.isEmpty())

            server.failArticleIds = setOf(101, 102)
            assertFalse(runNight("2026-12-03"))
            assertTrue(alertsText(messages).isEmpty())
            assertFalse(runNight("2026-12-04"))
            val alerts = alertsText(messages).lines().filter { it.isNotBlank() }
            assertEquals(1, alerts.size)
            assertTrue(alerts.single(), alerts.single().contains("article 1 failed"))
        }
    }

    @Test
    fun reportsOlderThanSixtyDaysAreRemoved() {
        val directory = Files.createTempDirectory("nightly-prune").toFile()
        val today = LocalDate.parse("2026-12-31")
        listOf("2026-11-01.jsonl", "2026-11-02.jsonl", "2026-12-30.jsonl", "other.jsonl")
            .forEach { name ->
                File(directory, name).writeText("{}\n", Charsets.UTF_8)
            }
        val deleted = pruneNightlyReports(directory, today)
        assertEquals(listOf("2026-11-01.jsonl"), deleted)
        assertFalse(File(directory, "2026-11-01.jsonl").exists())
        assertTrue(File(directory, "2026-11-02.jsonl").exists())
        assertTrue(File(directory, "2026-12-30.jsonl").exists())
        assertTrue(File(directory, "other.jsonl").exists())
    }

    private fun pointPublisherAt(server: LocalWordpress, sources: File) {
        val file = sources.resolve("publishers/newswire.json")
        val document = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val site = document.getValue("site").jsonObject
        val updated = JsonObject(
            document + mapOf(
                "homepage" to JsonPrimitive(server.origin),
                "site" to JsonObject(
                    site + mapOf(
                        "domains" to JsonArray(listOf(JsonPrimitive("127.0.0.1")))
                    )
                )
            )
        )
        file.writeText(
            Json.encodeToString(JsonElement.serializer(), updated) + "\n",
            Charsets.UTF_8
        )
    }

    private fun keepBrowserPipelineOnly(file: File) {
        val document = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val pipelines = document.getValue("pipelines").jsonObject
        val updated = JsonObject(
            document + mapOf(
                "pipelines" to JsonObject(pipelines.filterKeys { it == "en" })
            )
        )
        file.writeText(
            Json.encodeToString(JsonElement.serializer(), updated) + "\n",
            Charsets.UTF_8
        )
    }

    private fun breakLatestSelector(file: File) {
        val document = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val latest = document.getValue("latest").jsonObject
        val parse = latest.getValue("parse").jsonObject
        val brokenParse = JsonObject(parse + ("items" to JsonPrimitive("[*].missing_field")))
        val brokenLatest = JsonObject(latest + ("parse" to brokenParse))
        val changed = JsonObject(document + ("latest" to brokenLatest))
        file.writeText(
            Json.encodeToString(JsonElement.serializer(), changed) + "\n",
            Charsets.UTF_8
        )
    }

    private fun alertScript(directory: File, messages: File): File {
        val script = File(directory, "alert.sh")
        script.writeText(
            "#!/bin/sh\n" +
                "printf '%s\\n' \"\$1\" >> '${messages.absolutePath}'\n",
            Charsets.UTF_8
        )
        script.setExecutable(true)
        return script
    }

    private fun alertsText(messages: File): String =
        if (messages.isFile) messages.readText(Charsets.UTF_8) else ""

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

    private fun postsFor(now: Instant): List<FakePost> =
        (1..4).map { index ->
            FakePost(
                id = 100 + index,
                time = now.minusSeconds(index * 3600L),
                title = "Story $index"
            )
        }

    private data class FakePost(val id: Int, val time: Instant, val title: String)

    private class LocalWordpress : AutoCloseable {
        @Volatile var posts: List<FakePost> = emptyList()

        @Volatile var withImages: Boolean = true

        @Volatile var failArticleIds: Set<Int> = emptySet()

        private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
            .withZone(ZoneOffset.UTC)
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val origin: String get() = "https://127.0.0.1:${server.address.port}"

        init {
            server.createContext("/") { exchange ->
                try {
                    handle(exchange)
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

        private fun handle(exchange: HttpExchange) {
            val path = exchange.requestURI.path
            when {
                path == "/robots.txt" ->
                    answer(exchange, 200, "text/plain", "User-agent: *\nAllow: /\n")

                path == "/wp-json/wp/v2/posts" -> answerPosts(exchange)

                path.startsWith("/wp-json/wp/v2/posts/") ->
                    answerArticle(exchange, path.substringAfterLast('/'))

                else -> answer(exchange, 404, "text/plain", "not found\n")
            }
        }

        private fun answerPosts(exchange: HttpExchange) {
            val query = query(exchange)
            val perPage = query["per_page"]?.toIntOrNull() ?: 20
            val before = query["before"]?.let(::parseBefore)
            val selected = posts.sortedByDescending { it.time }
                .filter { post -> before == null || post.time.isBefore(before) }
                .take(perPage)
            val body = selected.joinToString(prefix = "[", postfix = "]") { post ->
                val time = format.format(post.time)
                val link = "$origin/story/${post.id}/"
                val image = "$origin/image/${post.id}.jpg"
                val embedded = if (withImages) {
                    ""","_embedded":{"wp:featuredmedia":[{"source_url":"$image"}]}"""
                } else {
                    ""
                }
                val excerpt = if (post.id in failArticleIds) {
                    ""
                } else {
                    "Reporters filed this account."
                }
                """{"id":${post.id},"date_gmt":"$time","link":"$link",""" +
                    """"title":{"rendered":"${post.title}"},""" +
                    """"excerpt":{"rendered":"$excerpt"}""" +
                    embedded + "}"
            }
            answer(exchange, 200, "application/json; charset=utf-8", body)
        }

        private fun answerArticle(exchange: HttpExchange, idText: String) {
            val post = posts.firstOrNull { it.id.toString() == idText }
            if (post == null) {
                answer(exchange, 404, "text/plain", "not found\n")
                return
            }
            if (post.id in failArticleIds) {
                answer(exchange, 500, "text/plain", "server error\n")
                return
            }
            val link = "$origin/story/${post.id}/"
            val body = """{"id":${post.id},"link":"$link",""" +
                """"title":{"rendered":"${post.title}"},""" +
                """"content":{"rendered":"<p>$ARTICLE_PHRASE</p>""" +
                """<p>The decision was announced after a long meeting in Colombo.</p>""" +
                """<p>Officials said the plan would be reviewed again next month.</p>"}}"""
            answer(exchange, 200, "application/json; charset=utf-8", body)
        }

        private fun parseBefore(raw: String): Instant? =
            runCatching { Instant.parse(raw) }.getOrNull()
                ?: runCatching { Instant.parse(raw + "Z") }.getOrNull()

        private fun query(exchange: HttpExchange): Map<String, String> {
            val raw = exchange.requestURI.rawQuery ?: return emptyMap()
            return raw.split('&').mapNotNull { part ->
                val pieces = part.split('=', limit = 2)
                if (pieces.isEmpty()) {
                    null
                } else {
                    URLDecoder.decode(pieces[0], "UTF-8") to
                        URLDecoder.decode(pieces.getOrElse(1) { "" }, "UTF-8")
                }
            }.toMap()
        }

        private fun answer(
            exchange: HttpExchange,
            code: Int,
            type: String,
            body: String
        ) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", type)
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }
}
