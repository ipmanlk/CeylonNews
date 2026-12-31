package xyz.navinda.ceylonnews.sources.tools

import java.io.PrintStream
import java.time.Instant
import okhttp3.Interceptor
import okhttp3.OkHttpClient

/** Reads one pipeline once and saves every answer it read into the shared corpus folder. */
internal class CaptureCommand(
    private val catalog: PipelineCatalog,
    private val corpus: Corpus,
    private val out: PrintStream = System.out,
    private val client: (Interceptor) -> OkHttpClient = ::liveClient
) {
    suspend fun run(id: String, articleLimit: Int = 5): Boolean {
        val pipeline = catalog.load(id)
        out.println("pipeline ${pipeline.id} - ${pipeline.name}")
        if (pipeline.needsBrowser) {
            out.println("  needs a phone: this recipe uses the browser")
            return true
        }
        val startedAt = Instant.now()
        val recorder = CaptureRecorder(corpus.pagesDirectory, pipeline.id)
        val engine = ToolEngine(pipeline, client(recorder), fixedClock(startedAt))
        val actual = snapshot(pipeline, catalog, engine, articleLimit) { phase ->
            recorder.phase = phase
        }
        val pages = recorder.pages()
        val previous = corpus.read(pipeline.id)
        val index = PipelineIndex(
            pipeline = pipeline.id,
            capturedAt = startedAt.toString(),
            clock = startedAt.toString(),
            pages = pages,
            expected = previous?.expected ?: ExpectedSummary()
        )
        corpus.write(index)

        val robots = pages.count { it.url.contains("/robots.txt") }
        val bytes = pages.sumOf { page -> corpus.pageFile(page).let { it.length() } }
        out.println(
            "  saved ${pages.size} answers (${pages.size - robots} pages, $robots robots, " +
                "${bytes / 1024} KB) in ${corpus.pageDirectory(pipeline.id)}"
        )
        out.println("  clock $startedAt")
        report(actual)
        out.println("  addresses:")
        pages.forEach { page ->
            out.println("    ${page.phase.padEnd(18)} ${page.method} ${page.url} -> ${page.status}")
        }
        out.println("  wrote ${corpus.indexFile(pipeline.id)}")
        if (index.expected.lists.isEmpty() && index.expected.articles.isEmpty()) {
            out.println(
                "  no expected results yet; run make sources-test ID=${pipeline.id} ACCEPT=1"
            )
        } else {
            out.println(
                "  kept ${index.expected.lists.size} list digests and " +
                    "${index.expected.articles.size} article digests"
            )
        }
        return actual.failures().isEmpty()
    }

    private fun report(actual: ExpectedPipeline) {
        actual.latest.forEach { (id, page) ->
            out.println("  latest $id: ${page.answerItems} entries, ${page.items.size} items")
        }
        actual.history.forEach { (id, pages) ->
            out.println(
                "  history $id: ${pages.size} pages, " +
                    pages.sumOf { it.answerItems }.toString() + " entries"
            )
        }
        val failed = actual.articles.count { it.failure != null }
        out.println("  articles: ${actual.articles.size} saved, $failed failed")
    }
}

internal fun ExpectedPipeline.failures(): List<String> = buildList {
    latest.forEach { (id, page) ->
        if (page.next?.startsWith("failed:") == true) add("latest $id: ${page.next}")
    }
    history.forEach { (id, pages) ->
        pages.forEachIndexed { index, page ->
            if (page.next?.startsWith("failed:") == true) {
                add("history $id page ${index + 1}: ${page.next}")
            }
        }
    }
    articles.forEachIndexed { index, article ->
        if (article.failure != null) add("article ${index + 1}: ${article.failure}")
    }
}
