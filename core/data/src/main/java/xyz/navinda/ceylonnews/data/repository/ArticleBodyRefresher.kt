package xyz.navinda.ceylonnews.data.repository

import androidx.room3.withWriteTransaction
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.content.StoredContentCodec
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.RejectedUrlEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.clean.ArticlePipeline
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.discovery.SourceArticleCandidate
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestor
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleBlockConverter
import xyz.navinda.ceylonnews.ingest.time.ArticleTimestampInput

/** Fetches and stores one article body when a reader opens it or prefetch promotes it. */
@Singleton
internal class ArticleBodyRefresher @Inject constructor(
    private val database: CnDatabase,
    private val sourceRepository: SourceRepository,
    private val ingestor: SourceIngestor,
    private val articleStore: ArticleStore,
    private val clock: Clock,
    private val generation: IngestGeneration
) : ArticleContentRefresher {
    override suspend fun refresh(articleId: String): Result<Unit> =
        refreshArticle(articleId, foreground = true)

    override suspend fun prefetch(articleId: String): Result<Unit> =
        refreshArticle(articleId, foreground = false)

    private suspend fun refreshArticle(articleId: String, foreground: Boolean): Result<Unit> {
        val article = database.articleDao().byId(articleId)
            ?: return Result.failure(IllegalArgumentException("article_missing"))
        val configured = sourceRepository.sourceLanguage(article.sourceId, article.language)
            ?: return Result.failure(IllegalArgumentException("source_pipeline_missing"))
        val (source, language) = configured
        if (!foreground && (language.discovery.browser || language.extraction.browser)) {
            return Result.failure(IllegalStateException("browser_source_deferred"))
        }
        val existing = database.articleContentDao().byArticleId(articleId)
        val existingBlocks = existing?.let {
            runCatching { StoredContentCodec.decodeBlocks(it) }.getOrNull()
        }
        if (existing != null && article.sourceRevision == source.revision &&
            existing.blocksVersion >= ArticleBlockConverter.VERSION &&
            !existing.bodyHtml.isNullOrBlank() &&
            existingBlocks?.blocks?.isNotEmpty() == true
        ) {
            return Result.success(Unit)
        }
        val now = clock.nowMillis()
        val databaseToken = generation.databaseToken()
        val owner = UUID.randomUUID().toString()
        if (database.articleDao().claimArticle(articleId, owner, now, now + LEASE_MILLIS) != 1) {
            return Result.failure(IllegalStateException("article_claimed"))
        }
        return try {
            withContext(Dispatchers.Default) {
                fetchAndStore(article, source, language, foreground, databaseToken)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        } finally {
            withContext(NonCancellable) {
                database.articleDao().releaseArticle(articleId, owner)
            }
        }
    }

    private suspend fun fetchAndStore(
        article: ArticleEntity,
        source: SourceConfig,
        language: SourceLanguage,
        foreground: Boolean,
        databaseToken: Long
    ): Result<Unit> {
        // Keep the original publisher evidence. Re-serializing the resolved
        // instant would turn a date-only value into a fake exact timestamp.
        val storedPublishedRaw = article.publishedRaw
        val candidate = SourceArticleCandidate(
            url = article.url,
            title = article.title,
            excerpt = article.excerpt,
            contentHtml = null,
            feedPublishedRaw = storedPublishedRaw,
            feedUpdatedRaw = null,
            imageUrl = article.imageUrl,
            feedPosition = article.feedPosition
        )
        val page = ingestor.extractArticle(source, language, candidate, foreground)
            ?: return Result.failure(IllegalStateException("article_body_unavailable"))
        val now = clock.nowMillis()
        val input = ArticleTimestampInput.fromPage(
            page,
            Instant.ofEpochMilli(article.ingestedAt),
            language.timezone ?: source.timezone,
            article.feedPosition,
            storedPublishedRaw
        ).copy(
            pagePublishedRaw = page.publishedRaw ?: article.publishedRaw,
            pagePublishedSource = page.publishedSource,
            pageUpdatedRaw = page.updatedRaw,
            pageUpdatedSource = page.updatedSource
        )
        val prepared = ArticlePipeline.prepare(
            page,
            language,
            input,
            Instant.ofEpochMilli(now),
            ingestor.feedFallbackPage(candidate)
        )
        val storedPage = if (prepared.extractor == "feed") {
            ingestor.feedFallbackPage(candidate) ?: page
        } else {
            page
        }
        val stored = ArticleRecordFactory.prepared(
            current = article,
            page = storedPage,
            prepared = prepared,
            sourceRevision = source.revision,
            now = now,
            preserveTimeOnMissing = true
        )
        if (stored == null) {
            if (databaseToken != generation.databaseToken()) {
                return Result.failure(IllegalStateException("ingest_generation_changed"))
            }
            reject(
                source.id,
                language.language,
                article,
                prepared.rejectionReason ?: "storage_limit"
            )
            return Result.failure(
                IllegalArgumentException(prepared.rejectionReason ?: "storage_limit")
            )
        }
        if (databaseToken != generation.databaseToken()) {
            return Result.failure(IllegalStateException("ingest_generation_changed"))
        }
        articleStore.storeContent(
            stored.article,
            stored.content,
            listOf(candidate.url, storedPage.canonicalUrl, stored.article.url).distinct()
        )
        return Result.success(Unit)
    }

    private suspend fun reject(
        sourceId: String,
        language: String,
        article: ArticleEntity,
        reason: String
    ) {
        val now = clock.nowMillis()
        database.withWriteTransaction {
            database.rejectedUrlDao().reject(
                RejectedUrlEntity(
                    article.url,
                    sourceId,
                    language,
                    reason,
                    now + REJECT_TTL_MILLIS
                )
            )
        }
    }

    private companion object {
        const val LEASE_MILLIS = 8 * 60_000L
        const val REJECT_TTL_MILLIS = 7 * 24 * 60 * 60_000L
    }
}
