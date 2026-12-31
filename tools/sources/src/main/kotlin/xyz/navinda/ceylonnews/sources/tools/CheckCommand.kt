package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.PrintStream
import java.time.Clock
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Listing

/**
 * Runs the light live check: the newest list, one older page and two articles for
 * every pipeline that needs no browser. Pipelines are grouped so two different
 * hosts run at once and one host runs one pipeline at a time. It appends one JSON
 * line per finished pipeline, so an interrupted run can continue.
 */
internal class CheckCommand(
    private val catalog: PipelineCatalog,
    private val reportFile: File,
    private val out: PrintStream = System.out
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    suspend fun run(
        ids: List<String> = catalog.ids(),
        fresh: Boolean = false,
        client: (Interceptor) -> OkHttpClient = ::liveClient,
        clock: Clock = Clock.systemUTC()
    ): Boolean {
        prepareReport(fresh)
        val finished = finishedPipelines()
        val pending = ids.filter { it !in finished }
        if (finished.isNotEmpty() && pending.size < ids.size) {
            out.println(
                "resuming ${reportFile.path}: ${ids.size - pending.size} pipeline(s) already finished"
            )
        }
        if (pending.isEmpty()) {
            out.println("nothing to check; ${finished.size} pipeline(s) already in the report")
            return true
        }
        val targets = pending.mapNotNull { id ->
            val pipeline = runCatching { catalog.load(id) }.getOrNull()
            if (pipeline == null) {
                writeFailure(id, "the pipeline could not be built")
                null
            } else {
                Target(pipeline, hostOf(pipeline))
            }
        }
        val skipped = targets.filter { it.pipeline.needsBrowser }
        if (skipped.isNotEmpty()) {
            out.println("${skipped.size} pipeline(s) need a phone and are not checked live")
        }
        val live = targets.filter { !it.pipeline.needsBrowser }
        val started = System.nanoTime()
        val done = AtomicInteger()
        val failures = AtomicInteger()
        val total = live.size
        for (batch in batchesOf(live, { it.host }, MAX_AT_ONCE)) {
            coroutineScope {
                batch.map { target ->
                    async {
                        val line = try {
                            check(target.pipeline, client, clock)
                        } catch (error: Exception) {
                            failureLine(
                                target.pipeline,
                                clock,
                                "the check stopped: " +
                                    (error.message ?: error.javaClass.simpleName),
                                isConnectionException(error)
                            )
                        }
                        write(line)
                        val counted = done.incrementAndGet()
                        if (!line.ok) failures.incrementAndGet()
                        out.println(
                            String.format(
                                java.util.Locale.ROOT,
                                "[%d/%d] %-28s %s  %s",
                                counted,
                                total,
                                target.pipeline.id,
                                if (line.ok) "PASS" else "FAIL",
                                summaryOf(line)
                            )
                        )
                        line.failures.forEach { out.println("        $it") }
                    }
                }.awaitAll()
            }
        }
        val took = (System.nanoTime() - started) / 1_000_000_000
        out.println()
        out.println(
            "Checked $total live pipeline(s) in ${took}s: " +
                "${total - failures.get()} passed, ${failures.get()} failed. " +
                "${skipped.size} more need a phone."
        )
        out.println("Report: ${reportFile.path}")
        return failures.get() == 0
    }

    private suspend fun check(
        pipeline: ToolPipeline,
        client: (Interceptor) -> OkHttpClient,
        clock: Clock
    ): CheckLine {
        val started = System.nanoTime()
        val recorder = TraceRecorder()
        val engine = ToolEngine(pipeline, client(recorder), clock)
        val failures = mutableListOf<String>()
        val failureKinds = mutableListOf<String?>()
        fun failed(message: String, kind: String?) {
            failures += message
            failureKinds += kind
        }
        val latestResults = mutableListOf<CheckList>()
        var firstItems: List<Item> = emptyList()
        val listing = pipeline.recipe.latest
        if (listing is Listing.SameAsHistory) {
            for (listId in catalog.latestListIds(pipeline.recipe)) {
                val result = engine.list.latest(
                    pipeline.recipe,
                    pipeline.sourceId,
                    lane = Lane.BACKGROUND,
                    listId = listId,
                    budget = RunBudget(4, 8L * 1024 * 1024)
                )
                latestResults += checkList(listId, result)
                if (result !is ListResult.Page) {
                    failed(
                        "latest ($listId): ${phaseFailure(result, recorder)}",
                        failureKind(result)
                    )
                } else if (firstItems.isEmpty()) {
                    firstItems = result.items.filter { it.rejected == null }
                }
            }
        } else {
            for (listId in catalog.latestListIds(pipeline.recipe)) {
                val phase = "latest ($listId)"
                val result = engine.list.latest(
                    pipeline.recipe,
                    pipeline.sourceId,
                    lane = Lane.BACKGROUND,
                    listId = listId,
                    budget = RunBudget(4, 8L * 1024 * 1024)
                )
                latestResults += checkList(listId, result)
                if (result !is ListResult.Page) {
                    failed("$phase: ${phaseFailure(result, recorder)}", failureKind(result))
                } else if (firstItems.isEmpty()) {
                    firstItems = result.items.filter { it.rejected == null }
                }
            }
        }
        val historyResults = mutableListOf<CheckList>()
        val history = pipeline.recipe.history as? History.Pages
        if (history == null) {
            historyResults += CheckList(list = "none", ok = true, failure = "no older-story list")
        } else if (listing !is Listing.SameAsHistory) {
            for (listId in catalog.historyListIds(pipeline.recipe)) {
                val result = engine.list.history(
                    pipeline.recipe,
                    pipeline.sourceId,
                    cursor = null,
                    lane = Lane.BACKGROUND,
                    listId = listId,
                    budget = RunBudget(4, 8L * 1024 * 1024)
                )
                historyResults += checkList(listId, result)
                if (result !is ListResult.Page) {
                    failed(
                        "history ($listId): ${phaseFailure(result, recorder)}",
                        failureKind(result)
                    )
                }
            }
        }
        val articleResults = mutableListOf<CheckArticle>()
        val chosen = firstItems.take(2)
        if (chosen.isEmpty()) {
            failed("articles: the newest list had no accepted stories", null)
        }
        for ((index, item) in chosen.withIndex()) {
            val raw = engine.article.fetch(
                pipeline.recipe,
                pipeline.sourceId,
                ArticleRef(
                    url = item.url,
                    ref = item.ref,
                    title = item.title,
                    time = item.time,
                    image = item.image,
                    inlineBody = item.inlineBody,
                    excerpt = item.excerptRaw
                ),
                Lane.TAP,
                RunBudget(4, 8L * 1024 * 1024)
            )
            val result = engine.article.process(pipeline.recipe, raw)
            val checked = when (result) {
                is ArticleResult.Success -> CheckArticle(
                    url = item.url,
                    ok = true,
                    textLength = result.text.length,
                    blocks = result.blocks.size,
                    hasImage = result.image != null
                )

                is ArticleResult.Failed -> CheckArticle(
                    url = item.url,
                    ok = false,
                    failure = describe(result.kind.name.lowercase(), result.detail, null),
                    failureKind = result.kind.name.lowercase()
                )
            }
            articleResults += checked
            if (!checked.ok) {
                failed("article ${index + 1}: ${checked.failure}", checked.failureKind)
            }
        }
        val anyContent = latestResults.any { it.ok && it.items > 0 } ||
            historyResults.any { it.ok && it.items > 0 } ||
            articleResults.any { it.ok }
        val connection = failures.isNotEmpty() &&
            !anyContent &&
            failureKinds.size == failures.size &&
            failureKinds.all { it in CONNECTION_FAILURE_KINDS }
        return CheckLine(
            pipeline = pipeline.id,
            name = pipeline.name,
            language = pipeline.language,
            host = hostOf(pipeline),
            checkedAt = clock.instant().toString(),
            ok = failures.isEmpty(),
            latest = latestResults,
            history = historyResults,
            articles = articleResults,
            failures = failures,
            durationMs = (System.nanoTime() - started) / 1_000_000,
            connection = connection,
            orderSlackMinutes = (pipeline.recipe.history as? History.Pages)
                ?.orderSlackMinutes
                ?.toLong()
                ?: 0L
        )
    }

    private fun checkList(listId: String, result: ListResult): CheckList = when (result) {
        is ListResult.Page -> {
            val accepted = result.items.filter { it.rejected == null }
            val order = measureOrder(walkStories(listId, accepted))
            CheckList(
                list = listId,
                ok = true,
                answerItems = result.answerItems,
                items = accepted.size,
                rejected = result.items.count { it.rejected != null },
                end = result.end?.reason?.name?.lowercase(),
                dates = datedItems(accepted).size,
                images = accepted.count { it.image != null },
                newestAt = newestTime(accepted)?.toString(),
                previousIssue = result.period?.previous == true,
                storyGapMinutes = storyGapMinutes(accepted),
                orderMinutes = order.suggestedMinutes
            )
        }

        ListResult.NotModified -> CheckList(list = listId, ok = true, end = "not_modified")

        is ListResult.Missing -> CheckList(
            list = listId,
            ok = false,
            failure = describe("missing issue", result.detail, result.status)
        )

        is ListResult.Failed -> CheckList(
            list = listId,
            ok = false,
            failure = describe(result.kind.name.lowercase(), result.detail, result.status),
            failureKind = result.kind.name.lowercase()
        )
    }

    private fun failureKind(result: ListResult): String? =
        (result as? ListResult.Failed)?.kind?.name?.lowercase()

    private fun phaseFailure(result: ListResult, recorder: TraceRecorder): String {
        val base = when (result) {
            is ListResult.Failed -> describe(
                result.kind.name.lowercase(),
                result.detail,
                result.status
            )

            ListResult.NotModified -> "not modified"

            is ListResult.Missing -> describe("missing issue", result.detail, result.status)

            is ListResult.Page -> "page"
        }
        val address = recorder.calls.lastOrNull()?.let { " at ${it.method} ${it.url}" }.orEmpty()
        return base + address
    }

    private fun describe(kind: String, detail: String?, status: Int?): String {
        val parts = mutableListOf(kind)
        if (status != null) parts += "HTTP $status"
        if (!detail.isNullOrBlank()) parts += detail
        return parts.joinToString(", ")
    }

    private fun summaryOf(line: CheckLine): String {
        val latest = line.latest.sumOf { it.items }
        val history = line.history.sumOf { it.items }
        val articles = line.articles.count { it.ok }
        val latestImages = line.latest.sumOf { it.images }
        val historyImages = line.history.sumOf { it.images }
        return "latest $latest ($latestImages with images), " +
            "history $history ($historyImages with images), articles $articles"
    }

    private fun prepareReport(fresh: Boolean) {
        reportFile.parentFile?.mkdirs()
        if (fresh || !reportFile.isFile) reportFile.writeText("")
    }

    private fun finishedPipelines(): Set<String> = finishedPipelines(reportFile, json)

    private fun write(line: CheckLine) {
        synchronized(this) {
            reportFile.appendText(json.encodeToString(line) + "\n", Charsets.UTF_8)
        }
    }

    private fun failureLine(
        pipeline: ToolPipeline,
        clock: Clock,
        reason: String,
        connection: Boolean = false
    ) = CheckLine(
        pipeline = pipeline.id,
        name = pipeline.name,
        language = pipeline.language,
        host = hostOf(pipeline),
        checkedAt = clock.instant().toString(),
        ok = false,
        failures = listOf(reason),
        connection = connection,
        orderSlackMinutes = (pipeline.recipe.history as? History.Pages)
            ?.orderSlackMinutes
            ?.toLong()
            ?: 0L
    )

    private fun writeFailure(id: String, reason: String) {
        val line = CheckLine(
            pipeline = id,
            name = id,
            language = "",
            host = "",
            checkedAt = java.time.Instant.now().toString(),
            ok = false,
            failures = listOf(reason)
        )
        write(line)
    }

    private fun hostOf(pipeline: ToolPipeline): String =
        pipeline.recipe.site.domains.firstOrNull()?.trim()?.trim('.')?.lowercase()
            ?: ""

    private data class Target(val pipeline: ToolPipeline, val host: String)

    private companion object {
        const val MAX_AT_ONCE = 2
    }
}
