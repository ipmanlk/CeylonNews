package xyz.navinda.ceylonnews.sources.tools

import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/** The result of one list answer, reduced to the values a saved test compares. */
internal suspend fun snapshot(
    pipeline: ToolPipeline,
    catalog: PipelineCatalog,
    engine: ToolEngine,
    articleLimit: Int = 5,
    onPhase: (String) -> Unit = {}
): ExpectedPipeline {
    val budget = RunBudget(200, 100L * 1024 * 1024)
    val latest = linkedMapOf<String, ExpectedPage>()
    var newestItems: List<Item> = emptyList()
    for (listId in catalog.latestListIds(pipeline.recipe)) {
        onPhase("latest:$listId")
        val result = engine.list.latest(
            pipeline.recipe,
            pipeline.sourceId,
            lane = Lane.SCROLL,
            listId = listId,
            budget = budget
        )
        latest[listId] = pageSnapshot(result)
        if (newestItems.isEmpty() && result is ListResult.Page) newestItems = result.items
    }

    val history = linkedMapOf<String, List<ExpectedPage>>()
    for (listId in catalog.historyListIds(pipeline.recipe)) {
        val pages = mutableListOf<ExpectedPage>()
        var cursor: Cursor? = null
        for (index in 0 until HISTORY_PAGES) {
            onPhase("history:$listId:${index + 1}")
            val result = engine.list.history(
                pipeline.recipe,
                pipeline.sourceId,
                cursor = cursor,
                lane = Lane.SCROLL,
                listId = listId,
                budget = budget
            )
            pages += pageSnapshot(result)
            val page = result as? ListResult.Page ?: break
            val next = page.next
            if (next == null || page.end != null) break
            cursor = next
        }
        history[listId] = pages
    }

    val articles = mutableListOf<ExpectedArticle>()
    for ((index, item) in chooseArticles(newestItems).take(articleLimit).withIndex()) {
        onPhase("article:${index + 1}")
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
            budget
        )
        articles += articleSnapshot(item.url, engine.article.process(pipeline.recipe, raw))
    }
    return ExpectedPipeline(latest, history, articles)
}

/** Five articles: two first, then a gallery, a video and the shortest story when present. */
internal fun chooseArticles(items: List<Item>, limit: Int = 5): List<Item> {
    val accepted = items.filter { it.rejected == null }
    if (accepted.size <= limit) return accepted
    val chosen = mutableListOf<Item>()
    fun add(item: Item?) {
        if (item != null && chosen.none { it.url == item.url } &&
            chosen.size < limit
        ) {
            chosen += item
        }
    }
    accepted.take(2).forEach { add(it) }
    add(accepted.firstOrNull { it.url.contains("gallery", ignoreCase = true) })
    add(accepted.firstOrNull { it.url.contains("video", ignoreCase = true) })
    add(accepted.minByOrNull { it.title.length })
    accepted.forEach { add(it) }
    return chosen
}

private fun pageSnapshot(result: ListResult): ExpectedPage = when (result) {
    is ListResult.Page -> ExpectedPage(
        answerItems = result.answerItems,
        items = result.items.map { item ->
            ExpectedItem(
                title = item.title.ifBlank { item.titleRaw },
                url = item.url,
                time = item.time?.at?.toString(),
                rejected = item.rejected
            )
        },
        next = result.next?.toString(),
        end = result.end?.let { "${it.reason}${it.detail?.let { detail -> ":$detail" } ?: ""}" }
    )

    ListResult.NotModified -> ExpectedPage(0, emptyList(), next = "not_modified")

    is ListResult.Missing -> ExpectedPage(
        answerItems = 0,
        items = emptyList(),
        next = "missing:${result.status ?: ""}"
    )

    is ListResult.Failed -> ExpectedPage(
        answerItems = 0,
        items = emptyList(),
        next = "failed:${result.kind}:${result.detail ?: ""}:${result.status ?: ""}"
    )
}

private fun articleSnapshot(url: String, result: ArticleResult): ExpectedArticle = when (result) {
    is ArticleResult.Success -> ExpectedArticle(
        url = url,
        title = result.title,
        source = result.source.name.lowercase(),
        textLength = result.text.length,
        blockCount = result.blocks.size,
        cleanBefore = result.cleanBefore,
        cleanAfter = result.cleanAfter,
        skips = result.cleanSkips.map { skip ->
            "${skip.step}:${skip.rule}:${skip.reason}:${skip.share ?: ""}"
        },
        tried = result.tried
    )

    is ArticleResult.Failed -> ExpectedArticle(
        url = url,
        failure = result.kind.name,
        detail = result.detail,
        tried = result.tried
    )
}

/** The first meaningful differences between two saved results. */
internal fun differences(expected: ExpectedPipeline, actual: ExpectedPipeline): List<String> {
    val changes = mutableListOf<String>()
    for (id in (expected.latest.keys + actual.latest.keys).distinct()) {
        val before = expected.latest[id]
        val after = actual.latest[id]
        when {
            before == null -> changes += "latest $id: new list"
            after == null -> changes += "latest $id: list disappeared"
            else -> changes += pageDifferences("latest $id", before, after)
        }
    }
    for (id in (expected.history.keys + actual.history.keys).distinct()) {
        val before = expected.history[id].orEmpty()
        val after = actual.history[id].orEmpty()
        if (before.size != after.size) {
            changes += "history $id: expected ${before.size} pages, got ${after.size}"
        }
        for (index in 0 until minOf(before.size, after.size)) {
            changes += pageDifferences("history $id page ${index + 1}", before[index], after[index])
        }
    }
    if (expected.articles.size != actual.articles.size) {
        changes += "articles: expected ${expected.articles.size}, got ${actual.articles.size}"
    }
    for (index in 0 until minOf(expected.articles.size, actual.articles.size)) {
        changes += articleDifferences(index + 1, expected.articles[index], actual.articles[index])
    }
    return changes.take(MAX_DIFFERENCES)
}

private fun pageDifferences(
    label: String,
    expected: ExpectedPage,
    actual: ExpectedPage
): List<String> {
    val changes = mutableListOf<String>()
    if (expected.answerItems != actual.answerItems) {
        changes += "$label: expected ${expected.answerItems} entries, got ${actual.answerItems}"
    }
    if (expected.next != actual.next) {
        changes += "$label: next expected ${expected.next}, got ${actual.next}"
    }
    if (expected.end != actual.end) {
        changes += "$label: end expected ${expected.end}, got ${actual.end}"
    }
    if (expected.items.size != actual.items.size) {
        changes += "$label: expected ${expected.items.size} items, got ${actual.items.size}"
    }
    for (index in 0 until minOf(expected.items.size, actual.items.size)) {
        val before = expected.items[index]
        val after = actual.items[index]
        if (before != after) {
            changes += "$label item ${index + 1}: expected " +
                "${quote(before.title)} ${before.url}, got ${quote(after.title)} ${after.url}"
            break
        }
    }
    return changes
}

private fun articleDifferences(
    index: Int,
    expected: ExpectedArticle,
    actual: ExpectedArticle
): List<String> {
    if (expected == actual) return emptyList()
    if (expected.failure != actual.failure) {
        return listOf(
            "article $index: expected ${expected.failure ?: "success"}, " +
                "got ${actual.failure ?: "success"}"
        )
    }
    return listOf(
        "article $index: expected ${quote(expected.title)} " +
            "${expected.textLength} chars, got ${quote(actual.title)} ${actual.textLength} chars"
    )
}

private fun quote(value: String?): String = "\"${value.orEmpty()}\""

private const val HISTORY_PAGES = 4
private const val MAX_DIFFERENCES = 12
