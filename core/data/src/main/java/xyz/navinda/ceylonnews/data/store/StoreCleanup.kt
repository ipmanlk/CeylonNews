package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.article.ArticleMaintenance
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.SitemapRemainderStore
import xyz.navinda.ceylonnews.ingest.engine.sitemapRemainderKey

/** What one cleanup considered, removed and returned. */
data class CleanupReport(
    val ran: Boolean = true,
    val stoppedWhileOpen: Boolean = false,
    val aggressive: Boolean = false,
    val prefetchPaused: Boolean = false,
    val storiesDeleted: Int = 0,
    val coverageTrimmedLists: Int = 0,
    val textDeleted: Int = 0,
    val rejectedDeleted: Int = 0,
    val attemptsDeleted: Int = 0,
    val rawRowsDeleted: Int = 0,
    val rawFilesDeleted: Int = 0,
    val removedPipelines: Int = 0,
    val reprocessed: Int = 0,
    val bytesBefore: Long = 0,
    val bytesAfter: Long = 0,
    val vacuumed: Boolean = false
)

/** One pipeline's cut, applied in one transaction that also shortens its coverage. */
private data class PipelineCleanup(
    val deleted: Int = 0,
    val rawFiles: List<String> = emptyList(),
    val trimmedLists: List<String> = emptyList()
)

private data class CleanupWork(
    val storiesDeleted: Int = 0,
    val coverageTrimmedLists: Int = 0,
    val textDeleted: Int = 0,
    val rejectedDeleted: Int = 0,
    val attemptsDeleted: Int = 0,
    val rawRowsDeleted: Int = 0,
    val rawFilesDeleted: Int = 0,
    val removedPipelines: Int = 0,
    val stoppedWhileOpen: Boolean = false
) {
    val changed: Boolean
        get() = storiesDeleted > 0 || textDeleted > 0 || rejectedDeleted > 0 ||
            attemptsDeleted > 0 || rawRowsDeleted > 0

    operator fun plus(other: CleanupWork) = CleanupWork(
        storiesDeleted = storiesDeleted + other.storiesDeleted,
        coverageTrimmedLists = coverageTrimmedLists + other.coverageTrimmedLists,
        textDeleted = textDeleted + other.textDeleted,
        rejectedDeleted = rejectedDeleted + other.rejectedDeleted,
        attemptsDeleted = attemptsDeleted + other.attemptsDeleted,
        rawRowsDeleted = rawRowsDeleted + other.rawRowsDeleted,
        rawFilesDeleted = rawFilesDeleted + other.rawFilesDeleted,
        removedPipelines = removedPipelines + other.removedPipelines,
        stoppedWhileOpen = stoppedWhileOpen || other.stoppedWhileOpen
    )
}

/**
 * Trims stored stories, coverage and cached text back to their limits. Each
 * pipeline is one transaction that shortens coverage before deleting anything, so a kill
 * leaves either the old state or a state whose coverage never claims a deleted story.
 * Stories of sources the catalog no longer lists are removed too, except saved and read
 * ones. Deletes run in batches; the write-ahead log is checkpointed and, when worthwhile,
 * the database file is vacuumed, which is when its size on disk really falls.
 *
 * The size limit is about used pages. A file that is large only because it has free pages
 * keeps the normal limits; the low-storage rules run when free storage is really low, or
 * when a normal pass still leaves more than 30 MB of used pages.
 */
class StoreCleanup(
    private val database: NewsDatabase,
    private val maintenance: ArticleMaintenance? = null,
    private val remainders: SitemapRemainderStore? = null,
    private val screens: OpenScreens = OpenScreens.AssumeOpen,
    private val listedPipelines: ListedPipelines,
    private val orderSlack: suspend (String) -> Duration,
    private val storage: StorageSpace = StorageSpace { Long.MAX_VALUE },
    private val clock: Clock = Clock { System.currentTimeMillis() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    vacuumCooldownMillis: Long = DEFAULT_VACUUM_COOLDOWN_MILLIS
) {
    private val space = StoreSpace(database, storage, clock, vacuumCooldownMillis)
    private val removals = RemovedPipelines(database, maintenance)

    suspend fun run(reprocessBudgetMillis: Long = DEFAULT_REPROCESS_BUDGET_MILLIS): CleanupReport =
        withContext(dispatcher) {
            if (screens.anyOpen()) {
                return@withContext CleanupReport(ran = false, stoppedWhileOpen = true)
            }
            val before = space.stats().bytes
            val storageLow = storage.availableBytes() < LOW_STORAGE_BYTES
            val now = clock.nowMillis()
            val (work, aggressive) = StoreWork.exclusive {
                var total = clean(
                    if (storageLow) CleanupLimits.LowStorage else CleanupLimits.Normal,
                    now
                )
                var usedLow = storageLow
                if (!storageLow && !total.stoppedWhileOpen && !screens.anyOpen() &&
                    space.stats().usedBytes > DATABASE_HARD_BYTES
                ) {
                    usedLow = true
                    total = total + clean(CleanupLimits.LowStorage, now)
                }
                total to usedLow
            }
            val vacuumed = if (work.changed) space.reclaim() else false
            val after = space.stats().bytes
            val reprocessed = if (!work.stoppedWhileOpen && !screens.anyOpen()) {
                reprocess(reprocessBudgetMillis)
            } else {
                0
            }
            CleanupReport(
                ran = true,
                stoppedWhileOpen = work.stoppedWhileOpen,
                aggressive = aggressive,
                prefetchPaused = aggressive,
                storiesDeleted = work.storiesDeleted,
                coverageTrimmedLists = work.coverageTrimmedLists,
                textDeleted = work.textDeleted,
                rejectedDeleted = work.rejectedDeleted,
                attemptsDeleted = work.attemptsDeleted,
                rawRowsDeleted = work.rawRowsDeleted,
                rawFilesDeleted = work.rawFilesDeleted,
                removedPipelines = work.removedPipelines,
                reprocessed = reprocessed,
                bytesBefore = before,
                bytesAfter = after,
                vacuumed = vacuumed
            )
        }

    private suspend fun clean(limits: CleanupLimits, now: Long): CleanupWork {
        var stories = 0
        var trimmedLists = 0
        var text = 0
        var rejected = 0
        var attempts = 0
        var rawRows = 0
        var rawFiles = 0
        var removed = 0
        var stopped = false
        val pipelines = database.pipelineDao().all()
        for (pipeline in pipelines) {
            if (screens.anyOpen()) {
                stopped = true
                break
            }
            val result = cleanPipeline(pipeline, limits, now)
            stories += result.deleted
            trimmedLists += result.trimmedLists.size
            if (result.rawFiles.isNotEmpty()) {
                result.rawFiles.forEach { maintenance?.deleteRawFiles(listOf(it)) }
                rawFiles += result.rawFiles.size
            }
            for (listId in result.trimmedLists) {
                val sourceId = pipeline.sourceId ?: pipeline.id.substringBefore('/')
                remainders?.remove(sitemapRemainderKey(sourceId, listId))
            }
        }
        val listed = listedPipelines.ids()
        if (!stopped && !screens.anyOpen() && listed != null) {
            val known = pipelines.map { it.id } +
                database.articleDao().pipelineIds() +
                database.coverageDao().pipelineIds() +
                database.recipeStateDao().all().map { it.pipelineId }
            for (id in known.filter { it !in listed }.toSortedSet()) {
                if (screens.anyOpen()) {
                    stopped = true
                    break
                }
                val cleaned = removals.clean(id)
                stories += cleaned.stories
                rawFiles += cleaned.files
                if (cleaned.removed) removed++
            }
        }
        if (!stopped && !screens.anyOpen()) {
            val content = database.articleContentDao()
            val keepPerLanguage = limits.textKeepPerLanguage
            val keepTotal = limits.textKeepTotal
            val unreadCutoff = now - days(limits.unreadTextDays)
            val readCutoff = now - days(limits.readTextDays)
            if (keepPerLanguage != null) {
                for (language in database.articleDao().languages()) {
                    if (screens.anyOpen()) {
                        stopped = true
                        break
                    }
                    text += content.pruneBodies(language, unreadCutoff, readCutoff, keepPerLanguage)
                }
            } else if (keepTotal != null) {
                text += content.pruneBodies(null, unreadCutoff, readCutoff, keepTotal)
            }
        }
        if (!stopped && !screens.anyOpen()) {
            rejected = database.rejectedDao().deleteExpired(now)
            attempts = database.fillAttemptDao().deleteOlderThan(now - days(limits.fillAttemptDays))
            maintenance?.cleanRaw()?.let {
                rawRows += it.rowsDeleted
                rawFiles += it.filesDeleted
            }
            if (limits == CleanupLimits.LowStorage) {
                maintenance?.clearUnsavedRaw()?.let {
                    rawRows += it.rowsDeleted
                    rawFiles += it.filesDeleted
                }
            }
        }
        return CleanupWork(
            storiesDeleted = stories,
            coverageTrimmedLists = trimmedLists,
            textDeleted = text,
            rejectedDeleted = rejected,
            attemptsDeleted = attempts,
            rawRowsDeleted = rawRows,
            rawFilesDeleted = rawFiles,
            removedPipelines = removed,
            stoppedWhileOpen = stopped
        )
    }

    private suspend fun cleanPipeline(
        pipeline: PipelineEntity,
        limits: CleanupLimits,
        now: Long
    ): PipelineCleanup {
        val pipelineId = pipeline.id
        val slack = orderSlack(pipelineId).takeIf { !it.isNegative } ?: Duration.ZERO
        val trimSlack = maxOf(slack, MIN_TRIM_SLACK)
        val rawFiles = mutableListOf<String>()
        var trimmed = emptyList<String>()
        var deleted = 0
        database.withWriteTransaction {
            val articles = database.articleDao()
            val newest = articles.newestSortAt(pipelineId) ?: return@withWriteTransaction
            val countCut = articles.sortAtAtOffset(pipelineId, limits.keepNewest - 1)
            val capCut = if (limits.keepAtMost > 0) {
                articles.sortAtAtOffset(pipelineId, limits.keepAtMost - 1)
            } else {
                null
            }
            val cut = cleanupCut(
                countCut = countCut,
                deepestAt = pipeline.deepestAt,
                deepestSeenAt = pipeline.deepestSeenAt,
                now = now,
                newest = newest,
                capCut = capCut,
                maxAgeDays = limits.maxAgeDays,
                useDeepest = limits.useDeepest,
                deepestWindowMillis = DEEPEST_WINDOW_MILLIS
            ) ?: return@withWriteTransaction
            val candidates = articles.cleanupCandidates(pipelineId, cut, limits.keepNewest)
            if (candidates.isEmpty()) return@withWriteTransaction
            // Coverage is shortened first, in this same transaction, so it never claims a
            // story the next statements delete. The extra millisecond keeps a story exactly
            // at the cut outside the claimed range when the recipe's slack is zero.
            val coverage = CoverageStore(database)
            val cutInstant = Instant.ofEpochMilli(cut)
            val changedLists = mutableListOf<String>()
            for (list in coverage.load(pipelineId)) {
                val shortened = list.trimmed(cutInstant, trimSlack)
                if (shortened.ranges == list.ranges) continue
                if (shortened.ranges.isEmpty()) {
                    database.coverageDao().deleteList(pipelineId, list.listId)
                } else {
                    coverage.saveList(pipelineId, list.listId, shortened.ranges, now)
                }
                changedLists += list.listId
            }
            database.coverageDao().clearEnded(pipelineId)
            trimmed = changedLists
            val content = database.articleContentDao()
            val search = database.articleSearchDao()
            for (chunk in candidates.chunked(DELETE_BATCH)) {
                rawFiles += content.rawFilesForRows(chunk)
                search.deleteRows(chunk)
                deleted += articles.deleteRows(chunk)
            }
        }
        return PipelineCleanup(deleted, rawFiles, trimmed)
    }

    private suspend fun reprocess(budgetMillis: Long): Int {
        val maintenance = maintenance ?: return 0
        if (budgetMillis <= 0) return 0
        var processed = 0
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMillis)
        while (System.nanoTime() < deadline) {
            if (screens.anyOpen()) break
            val report = maintenance.reprocess(REPROCESS_BATCH)
            processed += report.processed
            if (report.processed == 0) break
        }
        return processed
    }

    private companion object {
        const val DELETE_BATCH = 400
        const val REPROCESS_BATCH = 20
        const val DEFAULT_VACUUM_COOLDOWN_MILLIS = 24L * 60 * 60 * 1000
        const val DEFAULT_REPROCESS_BUDGET_MILLIS = 5L * 60 * 1000
        const val LOW_STORAGE_BYTES = 500L * 1024 * 1024
        const val DATABASE_HARD_BYTES = 30L * 1024 * 1024
        val DEEPEST_WINDOW_MILLIS = TimeUnit.HOURS.toMillis(48)
        val MIN_TRIM_SLACK = Duration.ofMillis(1)

        fun days(value: Long): Long = TimeUnit.DAYS.toMillis(value.coerceAtLeast(0))
    }
}
