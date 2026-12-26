package xyz.navinda.ceylonnews.data.feed

import java.nio.charset.StandardCharsets
import java.time.Instant
import xyz.navinda.ceylonnews.data.article.PreparedRaw
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.article.isWorthStoring
import xyz.navinda.ceylonnews.data.reading.countWords
import xyz.navinda.ceylonnews.data.store.ArticleBodyEntity
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredKeys
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.block.blocksJson
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/** The newest inline stories one refresh keeps text for. */
const val INLINE_BODY_LIMIT = 20

/** Text that was processed already, waiting for the story row it belongs to. */
internal data class PreparedBody(
    val url: String,
    val blocks: ByteArray,
    val text: String,
    val extractor: String,
    val fetchedAt: Instant,
    val raw: RawArticle? = null
)

/** A story the save transaction wrote for an item. */
internal data class SavedInlineStory(val rowId: Long, val url: String)

/**
 * Raw files written before a list transaction and keyed by story address. Files stay
 * until the transaction commits a row that uses them; replaced old files are deleted
 * only after that commit.
 */
internal class PreparedListSave(
    private val rawCopies: RawCopyStore?,
    private val raws: Map<String, PreparedRaw>
) {
    private val kept = mutableSetOf<String>()
    private val replaced = mutableSetOf<String>()

    fun rawFor(url: String): PreparedRaw? = raws[url]

    fun recordReplaced(file: String?) {
        if (!file.isNullOrBlank()) replaced += file
    }

    internal fun markKept(prepared: PreparedRaw) {
        kept += prepared.fileName
    }

    fun discardAll() {
        val store = rawCopies ?: return
        raws.values.forEach(store::discard)
    }

    fun commitCleanup() {
        val store = rawCopies ?: return
        raws.values.filter { it.fileName !in kept }.forEach(store::discard)
        replaced.forEach(store::deleteFile)
    }
}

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
                excerpt = item.excerpt,
                kind = ArticleAs.INLINE,
                fetchedAt = now,
                answerNow = now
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
                fetchedAt = now,
                raw = raw.copy(
                    failure = result.failure,
                    retryAt = result.retryAt,
                    detail = raw.detail
                )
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

/** Stores prepared text and raw copies inside the save transaction beside their stories. */
internal class InlineBodyWriter(
    database: NewsDatabase,
    private val rawCopies: RawCopyStore? = null
) {
    private val articles = database.articleDao()
    private val content = database.articleContentDao()
    private val writer = ArticleWriter(database)

    /** Prepares page and inline raw files outside the transaction, preferring a fill page. */
    fun prepare(
        items: List<Item>,
        prepared: List<PreparedBody>,
        now: Instant
    ): PreparedListSave {
        val store = rawCopies ?: return PreparedListSave(null, emptyMap())
        val raws = linkedMapOf<String, PreparedRaw>()
        for (item in items) {
            if (item.rejected != null || !item.filled) continue
            val url = item.url
            if (url.isBlank() || url in raws) continue
            val raw = item.rawArticle ?: continue
            if (!raw.isWorthStoring()) continue
            raws[url] = store.prepare(0, raw, now) ?: continue
        }
        for (body in prepared) {
            val url = body.url
            if (url.isBlank() || url in raws) continue
            val raw = body.raw ?: continue
            if (!raw.isWorthStoring()) continue
            raws[url] = store.prepare(0, raw, now) ?: continue
        }
        return PreparedListSave(store, raws)
    }

    suspend fun save(
        info: PipelineStoryInfo,
        prepared: List<PreparedBody>,
        rows: List<SavedInlineStory>,
        now: Instant
    ): StorySaveStats {
        val files = prepare(emptyList(), prepared, now)
        return try {
            val stats = savePrepared(info, prepared, rows, rows, files, now)
            files.commitCleanup()
            stats
        } catch (error: Exception) {
            files.discardAll()
            throw error
        }
    }

    suspend fun savePrepared(
        info: PipelineStoryInfo,
        prepared: List<PreparedBody>,
        inlineRows: List<SavedInlineStory>,
        savedRows: List<SavedInlineStory>,
        files: PreparedListSave,
        now: Instant
    ): StorySaveStats {
        val byUrl = prepared.associateBy { it.url }
        var bodies = 0
        for (row in inlineRows.distinctBy { it.rowId to it.url }) {
            val body = byUrl[row.url] ?: continue
            if (content.bodyFor(row.rowId) != null) continue
            val fallback = body.raw?.failure != null
            val stored = ArticleBodyEntity(
                articleRow = row.rowId,
                blocks = body.blocks,
                text = body.text,
                articleHash = if (fallback) null else info.articleHash ?: "",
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
                    article.copy(
                        wordCount = countWords(body.text),
                        changedAt = now.toEpochMilli()
                    )
                )
            }
            bodies++
        }
        for (row in savedRows.distinctBy { it.rowId }) {
            val preparedRaw = files.rawFor(row.url) ?: continue
            val body = content.bodyFor(row.rowId)
            val failed = if (body != null && body.articleHash == null) info.articleHash else null
            val entity = preparedRaw.forArticle(row.rowId).entity.copy(failedHash = failed)
            val existing = content.rawFor(row.rowId)
            content.saveRaw(entity)
            files.recordReplaced(existing?.file?.takeIf { it != entity.file })
            files.markKept(preparedRaw)
        }
        return StorySaveStats(bodies = bodies)
    }
}
