package xyz.navinda.ceylonnews.data.repository

import androidx.room3.withWriteTransaction
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.RejectedUrlEntity
import xyz.navinda.ceylonnews.data.db.entity.SourceStateEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.clean.ArticlePipeline
import xyz.navinda.ceylonnews.ingest.clean.ArticlePreparationInput
import xyz.navinda.ceylonnews.ingest.config.ArchiveType
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.discovery.DiscoveryBatch
import xyz.navinda.ceylonnews.ingest.discovery.SourceArticleCandidate
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestException
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestor
import xyz.navinda.ceylonnews.ingest.discovery.SourceValidators
import xyz.navinda.ceylonnews.ingest.extraction.ExtractedArticlePage
import xyz.navinda.ceylonnews.ingest.time.ArticleTimestampInput
import xyz.navinda.ceylonnews.ingest.time.ArticleTimestampPipeline
import xyz.navinda.ceylonnews.ingest.time.ResolvedTime

/** Discovers, persists and extracts one source-language pipeline under a lease. */
@Singleton
internal class SourceRefreshRunner @Inject constructor(
    private val database: CnDatabase,
    private val ingestor: SourceIngestor,
    private val articleStore: ArticleStore,
    private val generation: IngestGeneration,
    private val clock: Clock
) {
    suspend fun refresh(
        source: SourceConfig,
        language: SourceLanguage,
        foreground: Boolean,
        force: Boolean,
        budget: RefreshBudget,
        includeBodies: Boolean = true
    ): SourceRefreshResult {
        val browser = language.discovery.browser || language.extraction.browser
        if (browser && !foreground && language.discovery.browser) {
            return SourceRefreshResult(skipped = true)
        }
        val now = clock.nowMillis()
        val stateDao = database.sourceStateDao()
        val previous = stateDao.get(source.id, language.language)
        if (!force && previous != null && previous.nextDueAt > now) {
            return SourceRefreshResult(skipped = true)
        }
        val owner = UUID.randomUUID().toString()
        if (!stateDao.tryClaim(source.id, language.language, owner, now, now + LEASE_MILLIS)) {
            return SourceRefreshResult(skipped = true)
        }
        try {
            return refreshClaimed(
                source,
                language,
                foreground,
                browser,
                budget,
                owner,
                previous,
                includeBodies
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val message = errorMessage(error)
            stateDao.fail(
                source.id,
                language.language,
                owner,
                message,
                clock.nowMillis() + RefreshBackoff.delayMillis(previous?.failureCount ?: 0)
            )
            return SourceRefreshResult(failure = "${source.id}/${language.language}: $message")
        } finally {
            stateDao.release(source.id, language.language, owner)
        }
    }

    private suspend fun refreshClaimed(
        source: SourceConfig,
        language: SourceLanguage,
        foreground: Boolean,
        browser: Boolean,
        budget: RefreshBudget,
        owner: String,
        previous: SourceStateEntity?,
        includeBodies: Boolean
    ): SourceRefreshResult {
        val sourceState = database.sourceStateDao()
        val now = clock.nowMillis()
        val batch = ingestor.discover(
            source,
            language,
            SourceValidators(previous?.etag, previous?.lastModified),
            foreground
        )
        if (batch.notModified || batch.browserDeferred) {
            finish(source, language, owner, batch, now, 0, 0)
            return SourceRefreshResult(discovered = batch.candidates.size)
        }
        // A feed that used to produce head URLs but now returns nothing usually
        // means changed markup or a broken response, not a publisher with no news.
        // Keep the previous head and let the normal backoff retry it.
        if (batch.candidates.isEmpty() &&
            UrlListCodec.decode(previous?.headUrls).isNotEmpty()
        ) {
            throw IllegalStateException("empty_discovery")
        }
        val databaseToken = generation.databaseToken()
        val catalogToken = generation.catalogToken()
        val previousHead = UrlListCodec.decode(previous?.headUrls)
        val previousNewest = database.articleDao()
            .newestSortAt(source.id, language.language) ?: 0L
        val resolvedTimes = resolveFeedTimes(source, language, batch, now)
        val newCandidates = mutableListOf<Pair<SourceArticleCandidate, ResolvedTime>>()
        batch.candidates.forEachIndexed { index, candidate ->
            val rejected = database.rejectedUrlDao().isRejected(candidate.url, now)
            val existing = articleStore.existingArticleId(candidate.url)
            if (!rejected) {
                if (existing == null) {
                    newCandidates += candidate to resolvedTimes[index]
                } else {
                    candidate.title?.let { title ->
                        articleStore.fillMissingTitle(existing, title, now)
                    }
                    candidate.imageUrl?.let { image ->
                        articleStore.fillMissingImage(existing, image, now)
                    }
                    articleStore.fillMissingTime(existing, resolvedTimes[index], now)
                }
            }
        }
        val summaries = newCandidates.map { (candidate, time) ->
            ArticleRecordFactory.summary(source, language, candidate, now, time)
        }
        val aliases = newCandidates.mapIndexed { index, (candidate, _) ->
            summaries[index].id to listOf(candidate.url)
        }.toMap()
        val headUrls = batch.candidates
            .mapIndexed { index, candidate -> candidate.url to resolvedTimes[index].sortAt }
            .sortedByDescending { (_, sortAt) -> sortAt }
            .take(HEAD_URL_LIMIT)
            .map { (url, _) -> url }
        val headOverlaps = headUrls.any { it in previousHead }
        val gapDetected = language.archive.type != ArchiveType.None &&
            previousHead.isNotEmpty() &&
            previousNewest > 0L &&
            batch.candidates.size >= language.maxItems &&
            !headOverlaps
        if (databaseToken != generation.databaseToken() ||
            catalogToken != generation.catalogToken()
        ) {
            return SourceRefreshResult()
        }
        database.withWriteTransaction {
            articleStore.storeSummariesInTransaction(summaries, aliases)
            sourceState.recordHead(
                source.id,
                language.language,
                UrlListCodec.encode(headUrls),
                previousNewest
            )
            if (gapDetected) {
                val target = maxOf(
                    previousNewest,
                    now - GAP_MAX_DAYS * DAY_MILLIS
                )
                sourceState.recordGap(
                    source.id,
                    language.language,
                    "pending",
                    "no_url_overlap",
                    target,
                    null,
                    UrlListCodec.encode(previousHead.toList()),
                    now
                )
            }
            sourceState.complete(
                source.id,
                language.language,
                owner,
                batch.validators.etag,
                batch.validators.lastModified,
                now + language.refreshMinutes.coerceAtLeast(30) * MINUTE_MILLIS,
                now,
                batch.candidates.size,
                summaries.size,
                0
            )
        }
        if (!includeBodies) {
            return SourceRefreshResult(
                discovered = batch.candidates.size,
                summariesStored = summaries.size
            )
        }
        val bodyTargets = if (!foreground && language.extraction.browser) {
            emptyList()
        } else {
            bodyTargets(batch, language, source.revision, now)
        }
        val stored = extractBodies(source, language, foreground, browser, budget, bodyTargets)
        return SourceRefreshResult(
            discovered = batch.candidates.size,
            summariesStored = summaries.size,
            bodiesStored = stored.first,
            rejected = stored.second
        )
    }

    private fun resolveFeedTimes(
        source: SourceConfig,
        language: SourceLanguage,
        batch: DiscoveryBatch,
        now: Long
    ) = ArticleTimestampPipeline.resolveBatch(
        batch.candidates.map { candidate ->
            ArticleTimestampInput(
                url = candidate.url,
                firstSeen = Instant.ofEpochMilli(now),
                sourceTimezone = language.timezone ?: source.timezone,
                feedPosition = candidate.feedPosition,
                feedPublishedRaw = candidate.feedPublishedRaw,
                listingPublishedRaw = candidate.listingPublishedRaw,
                feedUpdatedRaw = candidate.feedUpdatedRaw,
                pagePublishedRaw = candidate.pagePublishedRaw,
                pagePublishedSource = candidate.pagePublishedSource,
                pageUpdatedRaw = candidate.pageUpdatedRaw,
                pageUpdatedSource = candidate.pageUpdatedSource
            )
        },
        language,
        Instant.ofEpochMilli(now)
    )

    private suspend fun bodyTargets(
        batch: DiscoveryBatch,
        language: SourceLanguage,
        sourceRevision: Int,
        now: Long
    ): List<Pair<SourceArticleCandidate, ArticleEntity>> {
        val targets = mutableListOf<Pair<SourceArticleCandidate, ArticleEntity>>()
        batch.candidates.take(language.headItems).forEach { candidate ->
            if (database.rejectedUrlDao().isRejected(candidate.url, now)) return@forEach
            val id = articleStore.existingArticleId(candidate.url) ?: return@forEach
            val article = database.articleDao().byId(id) ?: return@forEach
            val content = database.articleContentDao().byArticleId(id)
            if (content == null || article.sourceRevision != sourceRevision) {
                targets += candidate to article
            }
        }
        return targets
    }

    private suspend fun extractBodies(
        source: SourceConfig,
        language: SourceLanguage,
        foreground: Boolean,
        browser: Boolean,
        budget: RefreshBudget,
        targets: List<Pair<SourceArticleCandidate, ArticleEntity>>
    ): Pair<Int, Int> {
        val extracted = mutableListOf<ExtractedTarget>()
        for ((candidate, article) in targets) {
            if (!budget.canStart(browser)) break
            val page = ingestor.extractArticle(source, language, candidate, foreground)
                ?: continue
            val bodyBytes = page.bodyHtml.toByteArray(Charsets.UTF_8).size.toLong()
            budget.record(bodyBytes, browser)
            extracted += ExtractedTarget(candidate, article, page)
        }
        val inputs = extracted.map { target ->
            ArticlePreparationInput(
                target.page,
                ArticleTimestampInput.fromPage(
                    target.page,
                    Instant.ofEpochMilli(target.article.ingestedAt),
                    language.timezone ?: source.timezone,
                    target.candidate.feedPosition,
                    target.candidate.feedPublishedRaw,
                    target.candidate.feedUpdatedRaw
                ),
                ingestor.feedFallbackPage(target.candidate)
            )
        }
        val prepared = ArticlePipeline.prepareBatch(
            inputs,
            language,
            Instant.ofEpochMilli(clock.nowMillis())
        )
        var storedCount = 0
        var rejectedCount = 0
        extracted.zip(prepared).forEach { (target, result) ->
            val storedPage = if (result.extractor == "feed") {
                ingestor.feedFallbackPage(target.candidate) ?: target.page
            } else {
                target.page
            }
            val stored = ArticleRecordFactory.prepared(
                target.article,
                storedPage,
                result,
                source.revision,
                clock.nowMillis()
            )
            if (stored == null) {
                val now = clock.nowMillis()
                database.withWriteTransaction {
                    database.rejectedUrlDao().reject(
                        RejectedUrlEntity(
                            target.candidate.url,
                            source.id,
                            language.language,
                            result.rejectionReason ?: "storage_limit",
                            now + REJECT_TTL_MILLIS
                        )
                    )
                }
                rejectedCount++
            } else {
                articleStore.storeContent(
                    stored.article,
                    stored.content,
                    listOf(
                        target.candidate.url,
                        storedPage.canonicalUrl,
                        stored.article.url
                    ).distinct()
                )
                storedCount++
            }
        }
        return storedCount to rejectedCount
    }

    private suspend fun finish(
        source: SourceConfig,
        language: SourceLanguage,
        owner: String,
        batch: DiscoveryBatch,
        now: Long,
        discovered: Int,
        accepted: Int
    ) {
        database.withWriteTransaction {
            database.sourceStateDao().complete(
                source.id,
                language.language,
                owner,
                batch.validators.etag,
                batch.validators.lastModified,
                now + language.refreshMinutes.coerceAtLeast(30) * MINUTE_MILLIS,
                now,
                discovered,
                accepted,
                0
            )
        }
    }

    private fun errorMessage(error: Exception): String = when (error) {
        is SourceIngestException -> buildString {
            append(error.failure.kind.name.lowercase())
            error.failure.detail?.takeIf(::isSafeErrorDetail)?.let { detail ->
                append(':')
                append(detail)
            }
        }

        else -> error.message?.take(160) ?: error.javaClass.simpleName
    }

    private fun isSafeErrorDetail(value: String): Boolean =
        value.length in 1..48 && value.all { it.isLetterOrDigit() || it == '_' }

    private data class ExtractedTarget(
        val candidate: SourceArticleCandidate,
        val article: ArticleEntity,
        val page: ExtractedArticlePage
    )

    private companion object {
        const val HEAD_URL_LIMIT = 20
        const val GAP_MAX_DAYS = 7L
        const val DAY_MILLIS = 24 * 60 * 60_000L
        const val MINUTE_MILLIS = 60_000L
        const val LEASE_MILLIS = 8 * MINUTE_MILLIS
        const val REJECT_TTL_MILLIS = 7 * 24 * 60 * MINUTE_MILLIS
    }
}
