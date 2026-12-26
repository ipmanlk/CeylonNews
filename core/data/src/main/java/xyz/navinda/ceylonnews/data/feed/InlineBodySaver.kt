package xyz.navinda.ceylonnews.data.feed

import java.nio.charset.StandardCharsets
import java.time.Instant
import xyz.navinda.ceylonnews.data.reading.countWords
import xyz.navinda.ceylonnews.data.store.ArticleBodyEntity
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredKeys
import xyz.navinda.ceylonnews.ingest.clean.blocksJson
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/** The newest inline stories one refresh keeps text for. */
const val INLINE_BODY_LIMIT = 20

/** Text that was processed already, waiting for the story row it belongs to. */
internal data class PreparedBody(
    val url: String,
    val blocks: ByteArray,
    val text: String,
    val extractor: String,
    val fetchedAt: Instant
)

/** A story the save transaction wrote from a newest answer with inline text. */
internal data class SavedInlineStory(val rowId: Long, val url: String)

/**
 * Turns inline text into blocks before the save transaction, so a slow or blocked
 * article never holds the database. Stories that already have a body are left alone.
 */
internal class InlineBodyPreparer(database: NewsDatabase, private val inline: ArticleRunner?) {
    private val articles = database.articleDao()
    private val content = database.articleContentDao()

    suspend fun prepare(
        info: PipelineStoryInfo,
        recipe: Recipe,
        items: List<Item>,
        now: Instant
    ): List<PreparedBody> {
        val runner = inline ?: return emptyList()
        val prepared = mutableListOf<PreparedBody>()
        var considered = 0
        for (item in items) {
            if (considered >= INLINE_BODY_LIMIT) break
            val body = item.inlineBody?.takeIf { it.isNotBlank() } ?: continue
            considered++
            if (hasBody(info.pipelineId, item)) continue
            val raw = RawArticle(
                url = item.url,
                finalUrl = item.url,
                ref = item.ref,
                title = item.title,
                time = item.time,
                image = item.image,
                inlineBody = body,
                excerpt = item.excerpt
            )
            val result = runCatching { runner.process(recipe, raw) }.getOrNull()
            if (result !is ArticleResult.Success) continue
            val text = result.text.trim().takeIf { it.isNotEmpty() } ?: continue
            val blocks = result.blocks.blocksJson().toString().toByteArray(StandardCharsets.UTF_8)
            prepared += PreparedBody(
                url = item.url,
                blocks = blocks,
                text = text,
                extractor = result.source.name.lowercase(),
                fetchedAt = now
            )
        }
        return prepared
    }

    private suspend fun hasBody(pipelineId: String, item: Item): Boolean {
        val keys = item.keys.map { StoredKeys.of(it, pipelineId) }.toMutableList()
        if (item.url.isNotBlank()) keys += item.url
        return keys.distinct()
            .mapNotNull { articles.rowIdForKey(it) }
            .distinct()
            .any { rowId ->
                articles.byRowId(rowId)?.pipelineId == pipelineId && content.bodyFor(rowId) != null
            }
    }
}

/** Stores the prepared text inside the save transaction, beside the story it belongs to. */
internal class InlineBodyWriter(database: NewsDatabase) {
    private val articles = database.articleDao()
    private val content = database.articleContentDao()
    private val writer = ArticleWriter(database)

    suspend fun save(
        info: PipelineStoryInfo,
        prepared: List<PreparedBody>,
        rows: List<SavedInlineStory>,
        now: Instant
    ): StorySaveStats {
        val byUrl = prepared.associateBy { it.url }
        var bodies = 0
        for (row in rows) {
            val body = byUrl[row.url] ?: continue
            if (content.bodyFor(row.rowId) != null) continue
            val stored = ArticleBodyEntity(
                articleRow = row.rowId,
                blocks = body.blocks,
                text = body.text,
                articleHash = info.articleHash ?: "",
                extractor = body.extractor,
                contentHash = null,
                fetchedAt = body.fetchedAt.toEpochMilli(),
                checkedAt = body.fetchedAt.toEpochMilli(),
                bytes = body.blocks.size.toLong() +
                    body.text.toByteArray(StandardCharsets.UTF_8).size
            )
            content.saveBody(stored)
            writer.replaceSearchText(row.rowId, body.text)
            articles.byRowId(row.rowId)?.let { article ->
                articles.update(
                    article.copy(wordCount = countWords(body.text), changedAt = now.toEpochMilli())
                )
            }
            bodies++
        }
        return StorySaveStats(bodies = bodies)
    }
}
