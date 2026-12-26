package xyz.navinda.ceylonnews.data.article

import java.nio.charset.StandardCharsets
import java.time.Instant
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.saveIfCurrent
import xyz.navinda.ceylonnews.data.content.StoredContentCodec
import xyz.navinda.ceylonnews.data.reading.countWords
import xyz.navinda.ceylonnews.data.store.ArticleBodyEntity
import xyz.navinda.ceylonnews.data.store.ArticleRawEntity
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.clean.blocksJson
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.time.DateResolver
import xyz.navinda.ceylonnews.ingest.engine.time.Placement
import xyz.navinda.ceylonnews.ingest.engine.time.ResolvedTime
import xyz.navinda.ceylonnews.ingest.engine.time.StoredPosition
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin
import xyz.navinda.ceylonnews.ingest.engine.time.StoryPositions
import xyz.navinda.ceylonnews.ingest.engine.time.TimeStatus
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

internal enum class SaveStatus {
    ACCEPTED,
    REJECTED,
    STALE
}

private data class SaveOutcome(
    val status: SaveStatus,
    val oldFile: String? = null,
    val storedPrepared: Boolean = false
)

/**
 * Writes accepted article text, its raw copy and search text inside one generation-checked
 * transaction. The replacement rules decide whether an answer may replace stored text, and
 * the old raw file is deleted only after the new row commits.
 */
internal class ArticlePersister(
    private val database: NewsDatabase,
    private val catalog: CatalogStore,
    private val rawCopies: RawCopyStore
) {
    private val content = database.articleContentDao()
    private val articles = database.articleDao()
    private val saved = database.savedArticleDao()
    private val writer = ArticleWriter(database)

    suspend fun saveSuccess(
        row: StoredArticleEntity,
        recipe: Recipe,
        pipeline: CatalogPipeline,
        generation: Long,
        result: ArticleResult.Success,
        raw: RawArticle,
        rawFresh: Boolean,
        now: Instant
    ): SaveStatus {
        val fallback = result.failure != null
        val prepared = if (rawFresh && raw.isWorthStoring(result.failure)) {
            rawCopies.prepare(row.rowId, storedRaw(raw, result), now)
        } else {
            null
        }
        var kept = false
        try {
            val outcome = catalog.saveIfCurrent(pipeline.id, generation) {
                saveInside(row, recipe, pipeline, result, raw, rawFresh, prepared, now)
            }
            if (outcome == null || outcome.status == SaveStatus.STALE) return SaveStatus.STALE
            if (outcome.storedPrepared) {
                kept = true
                outcome.oldFile?.let(rawCopies::deleteFile)
            }
            return outcome.status
        } finally {
            if (!kept) prepared?.let(rawCopies::discard)
        }
    }

    private suspend fun saveInside(
        row: StoredArticleEntity,
        recipe: Recipe,
        pipeline: CatalogPipeline,
        result: ArticleResult.Success,
        raw: RawArticle,
        rawFresh: Boolean,
        prepared: PreparedRaw?,
        now: Instant
    ): SaveOutcome {
        val currentRow = articles.byRowId(row.rowId)
            ?: return SaveOutcome(SaveStatus.STALE)
        val existingBody = content.bodyFor(row.rowId)
        val existingRaw = content.rawFor(row.rowId)
        val currentHash = pipeline.hashes?.article
        val fallback = result.failure != null
        val recipeChanged = currentHash != null && existingBody?.articleHash != currentHash
        val isSaved = saved.byArticleId(currentRow.articleId) != null
        val rawStored = existingRaw != null || prepared != null
        val allowed = replacementAllowed(
            existing = existingBody,
            result = result,
            storedUpdatedAtMillis = currentRow.updatedAt,
            recipeChanged = recipeChanged,
            saved = isSaved,
            rawStored = rawStored
        )
        if (!allowed) {
            return saveRejectedInside(
                currentRow = currentRow,
                existingBody = existingBody,
                existingRaw = existingRaw,
                currentHash = currentHash,
                fallback = fallback,
                prepared = prepared,
                now = now
            )
        }
        val body = bodyFor(
            rowId = currentRow.rowId,
            result = result,
            existing = existingBody,
            raw = raw,
            rawFresh = rawFresh,
            now = now,
            articleHash = if (fallback) null else currentHash ?: ""
        )
        val updated = updatedRow(currentRow, recipe, result, raw, now)
        content.saveBody(body)
        val storedPrepared = prepared?.let { prepared ->
            val entity = prepared.entity.copy(
                failedHash = if (fallback) currentHash else null
            )
            content.saveRaw(entity)
            entity
        }
        if (storedPrepared == null && !fallback) {
            content.clearRawFailed(currentRow.rowId)
        }
        writer.saveStory(updated, emptyList(), searchText = result.text)
        val oldFile = storedPrepared?.let { entity ->
            existingRaw?.file?.takeIf { it != entity.file }
        }
        return SaveOutcome(SaveStatus.ACCEPTED, oldFile, storedPrepared != null)
    }

    private suspend fun saveRejectedInside(
        currentRow: StoredArticleEntity,
        existingBody: ArticleBodyEntity?,
        existingRaw: ArticleRawEntity?,
        currentHash: String?,
        fallback: Boolean,
        prepared: PreparedRaw?,
        now: Instant
    ): SaveOutcome {
        val storePrepared = prepared != null && (existingRaw == null || fallback)
        if (existingBody == null && !storePrepared) return SaveOutcome(SaveStatus.REJECTED)
        val storedEntity = if (storePrepared) {
            val entity = checkNotNull(prepared).entity.copy(
                failedHash = if (fallback) currentHash else null
            )
            content.saveRaw(entity)
            entity
        } else {
            null
        }
        if (existingBody != null) {
            content.saveBody(
                existingBody.copy(
                    articleHash = if (fallback) null else currentHash ?: "",
                    checkedAt = now.toEpochMilli()
                )
            )
        }
        val oldFile = storedEntity?.let { entity ->
            existingRaw?.file?.takeIf { it != entity.file }
        }
        return SaveOutcome(SaveStatus.REJECTED, oldFile, storedEntity != null)
    }

    /** Keeps a fresh raw copy when extraction failed, inside the same generation check. */
    suspend fun saveFailureRaw(
        row: StoredArticleEntity,
        pipeline: CatalogPipeline,
        generation: Long,
        raw: RawArticle,
        failure: FailureKind,
        now: Instant
    ): SaveStatus {
        if (!raw.isWorthStoring(failure)) return SaveStatus.REJECTED
        val prepared = rawCopies.prepare(row.rowId, raw, now) ?: return SaveStatus.REJECTED
        var kept = false
        try {
            val outcome = catalog.saveIfCurrent(pipeline.id, generation) {
                val currentRaw = content.rawFor(row.rowId)
                val entity = prepared.entity.copy(failedHash = pipeline.hashes?.article)
                content.saveRaw(entity)
                SaveOutcome(
                    SaveStatus.ACCEPTED,
                    currentRaw?.file?.takeIf { it != entity.file },
                    storedPrepared = true
                )
            }
            if (outcome == null || outcome.status == SaveStatus.STALE) return SaveStatus.STALE
            kept = true
            outcome.oldFile?.let(rawCopies::deleteFile)
            return SaveStatus.ACCEPTED
        } finally {
            if (!kept) rawCopies.discard(prepared)
        }
    }

    /** Remembers the recipe hash a stored raw copy just failed with. */
    suspend fun markRawFailed(
        row: StoredArticleEntity,
        pipeline: CatalogPipeline,
        generation: Long,
        hash: String
    ): SaveStatus {
        val saved = catalog.saveIfCurrent(pipeline.id, generation) {
            content.markRawFailed(row.rowId, hash)
            true
        }
        return if (saved == null) SaveStatus.STALE else SaveStatus.ACCEPTED
    }

    private fun storedRaw(raw: RawArticle, result: ArticleResult.Success): RawArticle =
        if (result.failure == null) {
            raw
        } else {
            raw.copy(
                failure = result.failure,
                retryAt = raw.retryAt ?: result.retryAt,
                detail = raw.detail
            )
        }

    private fun bodyFor(
        rowId: Long,
        result: ArticleResult.Success,
        existing: ArticleBodyEntity?,
        raw: RawArticle,
        rawFresh: Boolean,
        now: Instant,
        articleHash: String?
    ): ArticleBodyEntity {
        val json = result.blocks.blocksJson().toString()
        val blocks = json.toByteArray(StandardCharsets.UTF_8)
        return ArticleBodyEntity(
            articleRow = rowId,
            blocks = blocks,
            text = result.text,
            articleHash = articleHash,
            extractor = result.source.name.lowercase(),
            contentHash = StoredContentCodec.contentHash(json),
            fetchedAt = if (rawFresh) {
                raw.fetchedAt?.toEpochMilli() ?: now.toEpochMilli()
            } else {
                existing?.fetchedAt ?: raw.fetchedAt?.toEpochMilli() ?: now.toEpochMilli()
            },
            checkedAt = now.toEpochMilli(),
            bytes = blocks.size.toLong() +
                result.text.toByteArray(StandardCharsets.UTF_8).size
        )
    }

    private fun updatedRow(
        row: StoredArticleEntity,
        recipe: Recipe,
        result: ArticleResult.Success,
        raw: RawArticle,
        now: Instant
    ): StoredArticleEntity {
        val answerNow = raw.answerNow ?: raw.fetchedAt ?: now
        val resolved = DateResolver.resolve(
            listOfNotNull(result.published, result.updated),
            answerNow
        )
        val existing = storedPosition(row)
        val chosen = StoryPositions.seenAgain(
            existing = existing,
            incoming = resolved,
            incomingOrigin = existing.origin,
            firstSeen = Instant.ofEpochMilli(row.firstSeenAt),
            position = 0,
            now = answerNow
        )
        val time = chosen.time
        val image = result.image
        val newReferer = if (image != null || result.imageReferer != null) {
            result.imageReferer ?: imageRefererFor(recipe, row.url)
        } else {
            row.imageReferer
        }
        return row.copy(
            title = result.title.ifBlank { row.title },
            textLanguage = result.textLanguage ?: row.textLanguage,
            imageUrl = image?.url ?: row.imageUrl,
            imageWidth = image?.width ?: row.imageWidth,
            imageHeight = image?.height ?: row.imageHeight,
            imageReferer = newReferer,
            publishedAt = time.publishedAt?.toEpochMilli(),
            updatedAt = time.updatedAt?.toEpochMilli(),
            timePrecision = time.precision.name.lowercase(),
            timeConfidence = time.confidence,
            timeSource = time.source?.name?.lowercase(),
            timeStatus = time.status.name.lowercase(),
            timeRaw = time.raw,
            timeZone = time.zone,
            sortAt = chosen.sortAt.toEpochMilli(),
            pendingSortAt = chosen.pendingSortAt?.toEpochMilli(),
            placement = chosen.placement.name.lowercase(),
            changedAt = now.toEpochMilli(),
            wordCount = countWords(result.text)
        )
    }

    private fun storedPosition(row: StoredArticleEntity): StoredPosition = StoredPosition(
        sortAt = Instant.ofEpochMilli(row.sortAt),
        pendingSortAt = row.pendingSortAt?.let(Instant::ofEpochMilli),
        placement = runCatching {
            Placement.valueOf(row.placement.orEmpty().uppercase())
        }.getOrDefault(Placement.ESTIMATED),
        time = ResolvedTime(
            publishedAt = row.publishedAt?.let(Instant::ofEpochMilli),
            updatedAt = row.updatedAt?.let(Instant::ofEpochMilli),
            precision = precisionOf(row.timePrecision),
            confidence = row.timeConfidence ?: 0,
            source = sourceOf(row.timeSource),
            status = runCatching {
                TimeStatus.valueOf(row.timeStatus.orEmpty().uppercase())
            }.getOrDefault(TimeStatus.MISSING),
            raw = row.timeRaw,
            zone = row.timeZone
        ),
        origin = if (row.origin.equals(StoryOrigin.LATEST.name, ignoreCase = true)) {
            StoryOrigin.LATEST
        } else {
            StoryOrigin.HISTORY
        }
    )
}
