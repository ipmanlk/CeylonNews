package xyz.navinda.ceylonnews.sources.tools

import java.io.PrintStream
import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.net.RunBudget

/** Prints the saved articles' titles, dates, images and text for reading them against the page. */
internal class ReadCommand(
    private val catalog: PipelineCatalog,
    private val corpus: Corpus,
    private val out: PrintStream = System.out
) {
    suspend fun run(id: String): Boolean {
        val index = corpus.read(id)
        if (index == null) {
            out.println("No saved pages for $id; run make sources-capture ID=$id first.")
            return false
        }
        val pipeline = catalog.load(id)
        if (pipeline.needsBrowser) {
            out.println("  needs a phone: this recipe uses the browser")
            return true
        }
        if (!corpus.hasPages(index)) {
            out.println(
                "saved pages are not on this machine: looked in ${corpus.pageDirectory(id)}"
            )
            out.println("set SOURCES_CORPUS to the shared corpus folder")
            return false
        }
        val store = ReplayStore(corpus.pagesDirectory)
        store.load(index)
        val clock = try {
            fixedClock(Instant.parse(index.clock))
        } catch (error: Exception) {
            out.println("corpus clock is not a time: ${index.clock}")
            return false
        }
        val engine = ToolEngine(pipeline, liveClient(store), clock, skipGaps = true)
        val articles = expectedArticleCount(index)
        out.println("pipeline ${pipeline.id} - ${pipeline.name}")
        val items = newestItems(pipeline, engine)
        if (items.isEmpty()) {
            out.println("  the newest list has no accepted story")
            return false
        }
        var passed = true
        val chosen = chooseArticles(items, articles)
        chosen.forEachIndexed { position, item ->
            val raw = engine.article.fetch(
                pipeline.recipe,
                pipeline.sourceId,
                articleRef(item),
                Lane.TAP,
                RunBudget(48, 24L * 1024 * 1024)
            )
            val result = engine.article.process(pipeline.recipe, raw)
            out.println()
            report(position + 1, item, result)
            if (result !is ArticleResult.Success) passed = false
        }
        store.misses.take(5).forEach { miss ->
            out.println("missing saved page: $miss")
            passed = false
        }
        return passed
    }

    private suspend fun newestItems(pipeline: ToolPipeline, engine: ToolEngine): List<Item> {
        val budget = RunBudget(200, 100L * 1024 * 1024)
        for (listId in catalog.latestListIds(pipeline.recipe)) {
            val result = engine.list.latest(
                pipeline.recipe,
                pipeline.sourceId,
                lane = Lane.SCROLL,
                listId = listId,
                budget = budget
            )
            if (result is ListResult.Page && result.items.any { it.rejected == null }) {
                return result.items
            }
        }
        return emptyList()
    }

    private fun report(position: Int, item: Item, result: ArticleResult) {
        out.println("article $position: ${item.title.ifBlank { item.url }}")
        out.println("  ${item.url}")
        when (result) {
            is ArticleResult.Success -> {
                out.println("  read from ${result.source.name.lowercase()}")
                out.println("  title: ${result.title}")
                result.published?.let { out.println("  published: ${it.at}") }
                result.updated?.let { out.println("  updated: ${it.at}") }
                result.image?.let { out.println("  image: ${it.url}") }
                out.println(
                    "  ${result.text.length} characters, ${result.blocks.size} blocks" +
                        cleaner(result.cleanBefore, result.cleanAfter)
                )
                result.cleanSkips.forEach { skip ->
                    out.println(
                        "  cleaner skipped ${skip.step} '${skip.rule}': ${skip.reason}"
                    )
                }
                out.println("  text:")
                out.println(result.text)
                out.println("  end of text")
            }

            is ArticleResult.Failed -> {
                out.println("  failed: ${result.kind.name.lowercase()} ${result.detail.orEmpty()}")
                result.tried.forEach { out.println("  tried: $it") }
            }
        }
    }

    private fun cleaner(before: Int, after: Int): String {
        if (before <= 0) return ""
        val removed = (1.0 - after.toDouble() / before.toDouble()) * 100
        return " (${"%.1f".format(java.util.Locale.ROOT, removed)}% removed)"
    }

    private fun expectedArticleCount(index: PipelineIndex): Int =
        index.expected.articles.size.takeIf { it > 0 } ?: 5

    private fun articleRef(item: Item): ArticleRef = ArticleRef(
        url = item.url,
        ref = item.ref,
        title = item.title,
        time = item.time,
        image = item.image,
        inlineBody = item.inlineBody,
        excerpt = item.excerptRaw
    )
}
