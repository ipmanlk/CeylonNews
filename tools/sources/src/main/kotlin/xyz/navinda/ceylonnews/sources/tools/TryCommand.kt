package xyz.navinda.ceylonnews.sources.tools

import java.io.IOException
import java.io.PrintStream
import java.time.Clock
import okhttp3.OkHttpClient
import okhttp3.Request
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/** Runs one pipeline live and prints every phase in the order the app would read it. */
internal class TryCommand(
    private val catalog: PipelineCatalog,
    private val out: PrintStream = System.out
) {
    private data class PhaseFailure(val phase: String, val message: String)

    suspend fun run(
        id: String,
        url: String? = null,
        client: (okhttp3.Interceptor) -> OkHttpClient = ::liveClient,
        clock: Clock = Clock.systemUTC(),
        articleLimit: Int = 3,
        renderer: PageRenderer? = null
    ): Boolean {
        val pipeline = catalog.load(id, url)
        out.println(
            "pipeline ${pipeline.id} - ${pipeline.name} " +
                "(${pipeline.language}, ${pipeline.state})"
        )
        pipeline.reason?.let { out.println("  reason: $it") }
        if (pipeline.needsBrowser && renderer == null) {
            out.println("  needs a phone: this recipe uses the browser")
            return true
        }
        if (url != null) out.println("  list address replaced with $url")
        val recorder = TraceRecorder()
        val http = client(recorder)
        val engine = ToolEngine(pipeline, http, clock, renderer ?: PhoneOnlyRenderer)
        val budget = RunBudget(48, 24L * 1024 * 1024)
        val failures = mutableListOf<PhaseFailure>()
        var latestItems: List<Item> = emptyList()

        val latestIds = catalog.latestListIds(pipeline.recipe)
        for (listId in latestIds) {
            val label = "latest ($listId)"
            val started = System.nanoTime()
            val result = callPhase(recorder, label, "list") {
                engine.list.latest(
                    pipeline.recipe,
                    pipeline.sourceId,
                    lane = Lane.SCROLL,
                    listId = listId,
                    budget = budget
                )
            }
            reportList(result, label, started)
            when (result) {
                is ListResult.Page -> {
                    emptyListFailure(result)?.let { failures += PhaseFailure(label, it) }
                    if (latestItems.isEmpty()) latestItems = result.items
                }

                else -> failures += PhaseFailure(label, listFailure(result))
            }
        }

        for (listId in catalog.historyListIds(pipeline.recipe)) {
            val label = "history ($listId, page 1)"
            val started = System.nanoTime()
            val result = callPhase(recorder, label, "list") {
                engine.list.history(
                    pipeline.recipe,
                    pipeline.sourceId,
                    cursor = null,
                    lane = Lane.SCROLL,
                    listId = listId,
                    budget = budget
                )
            }
            reportList(result, label, started)
            if (result !is ListResult.Page) {
                failures += PhaseFailure(label, listFailure(result))
            } else {
                emptyListFailure(result)?.let { failures += PhaseFailure(label, it) }
            }
        }

        val accepted = latestItems.filter { it.rejected == null }
        if (accepted.isEmpty()) {
            out.println("  articles: no accepted stories from the newest list")
        } else {
            for ((index, item) in accepted.take(articleLimit).withIndex()) {
                val label = "article ${index + 1}"
                val started = System.nanoTime()
                val raw = callPhase(recorder, label, "article") {
                    engine.article.fetch(
                        pipeline.recipe,
                        pipeline.sourceId,
                        articleRef(item),
                        Lane.TAP,
                        budget
                    )
                }
                val result = engine.article.process(pipeline.recipe, raw)
                reportArticle(index + 1, item, result, started)
                if (result !is ArticleResult.Success) {
                    failures += PhaseFailure(label, articleFailure(result))
                    continue
                }
                val image = result.image ?: continue
                val imageLabel = "article ${index + 1} image"
                val status = callPhase(recorder, imageLabel, "image") {
                    fetchImage(http, image.url, result.imageReferer)
                }
                if (status == null || status >= 400) {
                    val answer = status?.let { "HTTP $it" } ?: "no answer"
                    failures += PhaseFailure(
                        imageLabel,
                        "$answer for ${image.url} with referer ${result.imageReferer ?: "none"}"
                    )
                }
            }
        }

        if (failures.isNotEmpty()) {
            out.println()
            out.println("FAILED at ${failures.first().phase}: ${failures.first().message}")
            if (failures.size > 1) {
                out.println("${failures.size} phases failed:")
                failures.forEach { out.println("  ${it.phase}: ${it.message}") }
            }
        } else {
            out.println()
            out.println("All phases passed")
        }
        return failures.isEmpty()
    }

    /** Asks for the lead image the way the app will: the same client and the recipe's referer. */
    private fun fetchImage(http: OkHttpClient, url: String, referer: String?): Int? = try {
        val request = Request.Builder().url(url).get()
        if (referer != null) request.header("Referer", referer)
        http.newCall(request.build()).execute().use { it.code }
    } catch (error: IOException) {
        null
    }

    private fun articleRef(item: Item): ArticleRef = ArticleRef(
        url = item.url,
        ref = item.ref,
        title = item.title,
        time = item.time,
        image = item.image,
        inlineBody = item.inlineBody,
        excerpt = item.excerptRaw
    )

    private suspend fun <T> callPhase(
        recorder: TraceRecorder,
        phase: String,
        kind: String,
        block: suspend () -> T
    ): T {
        out.println("  $phase ($kind)")
        val first = recorder.calls.size
        recorder.phase = phase
        val value = try {
            block()
        } finally {
            recorder.calls.drop(first).forEach { call ->
                out.println("    ${call.method} ${call.url} -> ${call.status}")
            }
        }
        return value
    }

    private fun reportList(result: ListResult, label: String, started: Long) {
        val took = (System.nanoTime() - started) / 1_000_000
        when (result) {
            is ListResult.Page -> {
                val accepted = result.items.count { it.rejected == null }
                val rejected = result.items.count { it.rejected != null }
                out.println(
                    "    answered ${result.answerItems} entries; " +
                        "$accepted shown; $rejected rejected; ${took}ms"
                )
                result.end?.let { out.println("    end: ${it.reason}") }
                result.next?.let { out.println("    next: $it") }
                result.singleTime?.let { out.println("    one time on the page: $it") }
                val shown = result.items.filter { it.rejected == null }
                if (shown.isEmpty()) out.println("    no accepted stories")
                shown.take(10).forEachIndexed { index, item ->
                    out.println(
                        "    ${index + 1}. ${item.time?.at ?: "no date"}  " +
                            "${item.title.ifBlank { item.titleRaw }}  ${item.url}"
                    )
                    if (item.titleRaw != item.title) {
                        out.println(
                            "       tidied title: \"${item.titleRaw}\" -> \"${item.title}\""
                        )
                    }
                    if (item.excerptRaw != item.excerpt) {
                        out.println(
                            "       tidied excerpt: \"${shorten(item.excerptRaw)}\" -> " +
                                "\"${shorten(item.excerpt)}\""
                        )
                    }
                }
                if (shown.size > 10) out.println("    ... ${shown.size - 10} more")
                result.items.filter { it.rejected != null }.forEach { item ->
                    out.println(
                        "    rejected: ${item.rejected} - " +
                            "${item.titleRaw.ifBlank { item.url }} ${item.url}"
                    )
                }
            }

            ListResult.NotModified -> out.println("    not modified (304); ${took}ms")

            is ListResult.Missing -> out.println(
                "    missing issue: ${listFailure(result)}; ${took}ms"
            )

            is ListResult.Failed -> out.println("    failed: ${listFailure(result)}; ${took}ms")
        }
    }

    private fun reportArticle(index: Int, item: Item, result: ArticleResult, started: Long) {
        val took = (System.nanoTime() - started) / 1_000_000
        when (result) {
            is ArticleResult.Success -> {
                out.println(
                    "    ok from ${result.source.name.lowercase()}; " +
                        "${result.text.length} chars; ${result.blocks.size} blocks; ${took}ms"
                )
                out.println("    title: ${result.title}")
                out.println(
                    "    cleaner: ${result.cleanBefore} -> ${result.cleanAfter} visible chars" +
                        removedShare(result.cleanBefore, result.cleanAfter)
                )
                if (result.source == ArticleAs.EXCERPT) {
                    out.println("    only the excerpt is shown: the article text was not found")
                }
                result.image?.let { image ->
                    out.println(
                        "    image: ${image.url} (referer ${result.imageReferer ?: "none"})"
                    )
                }
                out.println("    text:")
                result.text.lines().filter(String::isNotBlank).forEach { line ->
                    out.println("      ${line.trim()}")
                }
                result.cleanSkips.forEach { skip ->
                    out.println(
                        "    cleaner skipped ${skip.step} '${skip.rule}': " +
                            "${skip.reason}${skip.share?.let { " (${percent(it)})" } ?: ""}"
                    )
                }
                if (result.tried.isNotEmpty()) {
                    out.println(
                        "    tried: ${result.tried.joinToString(", ")}"
                    )
                }
                if (result.failure != null) {
                    out.println("    earlier attempt failed: ${result.failure}")
                }
            }

            is ArticleResult.Failed -> {
                out.println("    failed: ${articleFailure(result)}; ${took}ms")
                out.println("    story: ${item.title.ifBlank { item.url }} ${item.url}")
            }
        }
    }

    private fun removedShare(before: Int, after: Int): String {
        if (before <= 0) return ""
        val share = 1.0 - after.toDouble() / before.toDouble()
        return " (${percent(share)} removed)"
    }

    private fun percent(value: Double): String =
        "%.1f%%".format(java.util.Locale.ROOT, value * 100)

    private fun shorten(value: String?): String {
        val text = value.orEmpty().replace("\n", " ")
        return if (text.length <= 120) text else text.take(120) + "..."
    }

    private fun listFailure(result: ListResult): String = when (result) {
        is ListResult.Failed -> describe(result.kind.name.lowercase(), result.detail, result.status)
        ListResult.NotModified -> "not modified"
        is ListResult.Missing -> describe("missing issue", result.detail, result.status)
        is ListResult.Page -> "page"
    }

    /** A list answer that carried no entries without proving its end, or no usable stories. */
    private fun emptyListFailure(result: ListResult.Page): String? {
        if (result.sitemap.isNotEmpty()) return null
        if (result.answerItems == 0 && result.end == null) {
            return "0 entries in the answer; the list selectors may no longer match"
        }
        if (result.answerItems > 0 && result.items.none { it.rejected == null }) {
            return "${result.answerItems} entries, none accepted; " +
                "the list or link rules may no longer match"
        }
        return null
    }

    private fun articleFailure(result: ArticleResult): String = when (result) {
        is ArticleResult.Failed -> describe(result.kind.name.lowercase(), result.detail, null)
        is ArticleResult.Success -> "success"
    }

    private fun describe(kind: String, detail: String?, status: Int?): String {
        val parts = mutableListOf(kind)
        if (status != null) parts += "HTTP $status"
        if (!detail.isNullOrBlank()) parts += detail
        if (detail == "needs_phone") parts += "needs a phone"
        return parts.joinToString(", ")
    }
}
