package xyz.navinda.ceylonnews.data.repository

import androidx.room3.withWriteTransaction
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.SourceStateEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.config.ArchiveConfig
import xyz.navinda.ceylonnews.ingest.config.ArchiveTransport
import xyz.navinda.ceylonnews.ingest.config.ArchiveType
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.discovery.ArchiveCursor
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestException
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestor
import xyz.navinda.ceylonnews.ingest.time.ArticleTimestampInput
import xyz.navinda.ceylonnews.ingest.time.ArticleTimestampPipeline

/** Why an archive page is being requested. */
enum class ArchiveReason {
    Depth,
    Gap,
    Manual
}

/** How one archive page finished. */
internal enum class ArchiveStop {
    Overlap,
    NoNewUrls,
    AgeLimit,
    BrowserDeferred,
    None
}

internal data class ArchiveResult(
    val sourceId: String,
    val language: String,
    val inserted: Int,
    val stop: ArchiveStop,
    val gapState: String
)

/**
 * Walks one page of a publisher's older articles. It shares the source lease
 * with refresh, writes summaries only, and keeps cursor and gap state durable
 * so a deep history closes across several bounded runs.
 */
@Singleton
internal class SourceArchiveRunner @Inject constructor(
    private val database: CnDatabase,
    private val ingestor: SourceIngestor,
    private val articleStore: ArticleStore,
    private val generation: IngestGeneration,
    private val clock: Clock
) {
    suspend fun archive(
        source: SourceConfig,
        language: SourceLanguage,
        reason: ArchiveReason,
        foreground: Boolean
    ): ArchiveResult {
        val config = language.archive
        val skip = ArchiveResult(source.id, language.language, 0, ArchiveStop.None, "none")
        if (config.type == ArchiveType.None) return skip
        if (config.transport == ArchiveTransport.Browser && !foreground) {
            return skip.copy(stop = ArchiveStop.BrowserDeferred)
        }
        val databaseToken = generation.databaseToken()
        val catalogToken = generation.catalogToken()
        val stateDao = database.sourceStateDao()
        val owner = UUID.randomUUID().toString()
        val now = clock.nowMillis()
        var state: SourceStateEntity? = null
        if (!stateDao.tryClaim(source.id, language.language, owner, now, now + LEASE_MILLIS)) {
            return skip
        }
        try {
            val hash = configHash(config)
            state = stateDao.get(source.id, language.language)
            if (state == null || state.archiveConfigHash != hash) {
                stateDao.resetArchive(source.id, language.language, config.type.name, hash)
                state = stateDao.get(source.id, language.language)
            }
            val storedOldest = database.articleDao()
                .oldestSortAt(source.id, language.language) ?: now
            val effectiveTarget = state?.gapTargetAt
            val anchor = when (reason) {
                // A gap walk starts at the newest row and moves back until it
                // meets the stored head, so it never skips the missing window.
                ArchiveReason.Gap -> now

                ArchiveReason.Depth, ArchiveReason.Manual ->
                    state?.depthCursorAt ?: storedOldest
            }
            val token = if (reason == ArchiveReason.Gap) {
                state?.gapCursorToken ?: if (config.type == ArchiveType.WordPressRest) {
                    null
                } else {
                    config.firstPage.toString()
                }
            } else {
                state?.depthToken
            }
            if (reason == ArchiveReason.Gap) {
                stateDao.recordGap(
                    source.id,
                    language.language,
                    "running",
                    state?.gapReason,
                    effectiveTarget,
                    state?.gapCursorToken,
                    state?.gapStopUrls,
                    now
                )
            }
            val known = database.articleUrlDao()
                .urlsFor(source.id, language.language)
                .toSet()
            val page = ingestor.discoverArchivePage(
                source = source,
                language = language,
                cursor = ArchiveCursor(token, anchor),
                knownUrls = known,
                nowMillis = now,
                foreground = foreground
            )
            val fresh = page.candidates.filter { candidate ->
                candidate.url !in known &&
                    !database.rejectedUrlDao().isRejected(candidate.url, now) &&
                    articleStore.existingArticleId(candidate.url) == null
            }
            val resolved = ArticleTimestampPipeline.resolveBatch(
                fresh.mapIndexed { index, candidate ->
                    ArticleTimestampInput(
                        url = candidate.url,
                        firstSeen = Instant.ofEpochMilli(
                            anchor - (index + 1).toLong() * ANCHOR_STEP_MILLIS
                        ),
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
            val summaries = fresh.mapIndexed { index, candidate ->
                ArticleRecordFactory.summary(
                    source,
                    language,
                    candidate,
                    now,
                    resolved[index],
                    discoveredVia = "archive"
                )
            }
            val oldestSort = summaries.minOfOrNull { it.sortAt } ?: anchor
            val emptyPages = if (page.newCandidates == 0) {
                (state?.archiveEmptyPages ?: 0) + 1
            } else {
                0
            }
            val stopUrls = UrlListCodec.decode(state?.gapStopUrls)
            val gapReached = reason == ArchiveReason.Gap && effectiveTarget != null &&
                (oldestSort <= effectiveTarget || page.candidates.any { it.url in stopUrls })
            val stop = when {
                gapReached -> ArchiveStop.Overlap
                page.reachedAgeLimit -> ArchiveStop.AgeLimit
                page.newCandidates == 0 && emptyPages >= 2 -> ArchiveStop.NoNewUrls
                else -> ArchiveStop.None
            }
            if (databaseToken != generation.databaseToken() ||
                catalogToken != generation.catalogToken()
            ) {
                return skip
            }
            database.withWriteTransaction {
                if (summaries.isNotEmpty()) {
                    articleStore.storeSummariesInTransaction(
                        summaries,
                        summaries.associate { article -> article.id to listOf(article.url) }
                    )
                }
                if (reason == ArchiveReason.Gap) {
                    stateDao.recordGap(
                        source.id,
                        language.language,
                        if (gapReached) "repaired" else "pending",
                        if (gapReached) ArchiveStop.Overlap.name.lowercase() else null,
                        if (gapReached) null else effectiveTarget,
                        if (gapReached) null else page.nextToken,
                        if (gapReached) null else state?.gapStopUrls,
                        now
                    )
                } else {
                    stateDao.recordDepthPage(
                        source.id,
                        language.language,
                        oldestSort,
                        page.nextToken ?: "",
                        stop == ArchiveStop.NoNewUrls || stop == ArchiveStop.AgeLimit,
                        emptyPages,
                        now
                    )
                }
            }
            return ArchiveResult(
                sourceId = source.id,
                language = language.language,
                inserted = summaries.size,
                stop = stop,
                gapState = if (reason == ArchiveReason.Gap) {
                    if (gapReached) "repaired" else "pending"
                } else {
                    "none"
                }
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val message = (error as? SourceIngestException)?.failure?.kind?.name?.lowercase()
                ?: error.javaClass.simpleName
            stateDao.failArchive(source.id, language.language, message)
            if (reason == ArchiveReason.Gap) {
                stateDao.recordGap(
                    source.id,
                    language.language,
                    "incomplete",
                    message,
                    state?.gapTargetAt,
                    null,
                    state?.gapStopUrls,
                    clock.nowMillis()
                )
            }
            return ArchiveResult(
                source.id,
                language.language,
                0,
                ArchiveStop.None,
                if (reason == ArchiveReason.Gap) "incomplete" else "none"
            )
        } finally {
            stateDao.release(source.id, language.language, owner)
        }
    }

    /** Stable fingerprint of the archive rules, so a config change resets cursors. */
    fun configHash(config: ArchiveConfig): String {
        val material = listOf(
            config.type.name,
            config.transport.name,
            config.url.orEmpty(),
            config.pageSize.toString(),
            config.fields,
            config.param.orEmpty(),
            config.firstPage.toString(),
            config.path.orEmpty()
        ).joinToString("|")
        return MessageDigest.getInstance("SHA-256")
            .digest(material.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val LEASE_MILLIS = 8 * 60_000L
        const val ANCHOR_STEP_MILLIS = 1_000L
    }
}
