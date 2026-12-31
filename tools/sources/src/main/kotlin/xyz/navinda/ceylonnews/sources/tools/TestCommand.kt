package xyz.navinda.ceylonnews.sources.tools

import java.io.PrintStream
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Reads saved pages and compares each pipeline with the expected results beside them. */
internal class TestCommand(
    private val catalog: PipelineCatalog,
    private val corpus: Corpus,
    private val out: PrintStream = System.out,
    private val workers: Int = 2
) {
    private data class Result(
        val id: String,
        val passed: Boolean,
        val lines: List<String>,
        val accepted: ExpectedPipeline? = null
    )

    suspend fun run(ids: List<String>?, accept: Boolean): Boolean {
        val saved = corpus.ids()
        val wanted = chooseIds(ids, saved)
        if (wanted.isEmpty()) {
            out.println("No saved pages. Run make sources-capture ID=publisher/language first.")
            return false
        }
        val semaphore = Semaphore(workers.coerceAtLeast(1))
        val results = coroutineScope {
            wanted.map { id ->
                async {
                    semaphore.withPermit { check(id, accept) }
                }
            }.awaitAll()
        }
        results.forEach { result ->
            out.println("${if (result.passed) "PASS" else "FAIL"} ${result.id}")
            result.lines.forEach { out.println("  $it") }
        }
        if (accept) {
            results.forEach { result ->
                val actual = result.accepted ?: return@forEach
                val index = corpus.read(result.id) ?: return@forEach
                corpus.writeExpected(result.id, actual)
                corpus.write(index.copy(expected = summaryOf(actual)))
            }
            out.println("Saved expected results beside the pages in ${corpus.pagesDirectory}")
            out.println("Saved section digests in ${corpus.indexDirectory}")
        }
        val failed = results.count { !it.passed }
        out.println()
        out.println(
            if (failed == 0) {
                "${results.size} pipelines pass"
            } else {
                "$failed of ${results.size} pipelines fail"
            }
        )
        return failed == 0
    }

    private fun chooseIds(ids: List<String>?, saved: List<String>): List<String> {
        if (ids != null && ids.isNotEmpty()) {
            val missing = ids.filter { it !in saved }
            missing.forEach {
                out.println("No saved pages for $it; run make sources-capture ID=$it first.")
            }
            return ids.filter { it in saved }
        }
        return saved
    }

    private suspend fun check(id: String, accept: Boolean): Result {
        val index = corpus.read(id) ?: return Result(id, false, listOf("no saved pages"))
        val pipeline = try {
            catalog.load(id)
        } catch (error: Exception) {
            return Result(id, false, listOf("recipe does not build: ${error.message}"))
        }
        if (pipeline.needsBrowser) {
            return Result(id, true, listOf("needs a phone: this recipe uses the browser"))
        }
        if (!corpus.hasPages(index)) {
            return Result(
                id,
                false,
                listOf(
                    "saved pages are not on this machine: looked in ${corpus.pageDirectory(id)}",
                    "set SOURCES_CORPUS to the shared corpus folder, " +
                        "or run make sources-capture ID=$id"
                )
            )
        }
        val expected = if (accept) null else corpus.readExpected(id)
        if (!accept) {
            if (expected == null) {
                return Result(
                    id,
                    false,
                    listOf(
                        "expected results are not beside the pages: ${corpus.expectedFile(id)}",
                        "run make sources-test ID=$id ACCEPT=1 to record them"
                    )
                )
            }
            val mismatch = digestMismatch(index.expected, expected)
            if (mismatch != null) {
                return Result(
                    id,
                    false,
                    listOf(
                        mismatch,
                        "run make sources-test ID=$id ACCEPT=1 to record them"
                    )
                )
            }
        }
        val store = ReplayStore(corpus.pagesDirectory)
        store.load(index)
        val clock = try {
            fixedClock(Instant.parse(index.clock))
        } catch (error: Exception) {
            return Result(id, false, listOf("corpus clock is not a time: ${index.clock}"))
        }
        val engine = ToolEngine(pipeline, liveClient(store), clock, skipGaps = true)
        val articleLimit = expected?.articles?.size
            ?: index.expected.articles.size.takeIf { it > 0 }
            ?: 5
        val actual = snapshot(pipeline, catalog, engine, articleLimit)
        val lines = mutableListOf<String>()
        if (store.misses.isNotEmpty()) {
            lines += "missing saved pages:"
            store.misses.take(5).forEach { lines += "  $it" }
            if (store.misses.size > 5) lines += "  ... ${store.misses.size - 5} more"
        }
        if (accept) {
            lines += "accepted ${actual.latest.size} lists, " +
                "${actual.history.size} history lists, ${actual.articles.size} articles"
            lines += "${sectionDigests(summaryOf(actual)).size} section digests"
            actual.failures().forEach { lines += it }
            return Result(id, true, lines, actual)
        }
        val committed = checkNotNull(expected)
        val changes = differences(committed, actual)
        lines += changes
        val passed = changes.isEmpty() && store.misses.isEmpty()
        if (passed) {
            lines += "matches ${committed.latest.size} lists, " +
                "${committed.history.values.sumOf { it.size }} history pages, " +
                "${committed.articles.size} articles"
        }
        return Result(id, passed, lines)
    }
}
