package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage

/** Runs source discovery before a bounded batch of article-body requests. */
@Singleton
class RefreshCoordinator @Inject constructor(
    private val sourceRepository: SourceRepository,
    private val sourceRunner: SourceRefreshRunner,
    private val archiveRunner: SourceArchiveRunner,
    private val database: CnDatabase,
    private val settings: SettingsRepository,
    private val clock: Clock
) {
    suspend fun refresh(
        language: String?,
        sourceIds: Set<String>? = null,
        foreground: Boolean = false,
        force: Boolean = false
    ): Result<RefreshReport> = try {
        val sources = sourceRepository.bundle().sources
            .filter { sourceIds == null || it.id in sourceIds }
            .flatMap { source -> source.languages.map { source to it } }
            .filter { (_, pipeline) -> language == null || pipeline.language == language }
        val budget = if (foreground) {
            RefreshBudget(12, 25L * 1024 * 1024, 3, 15L * 1024 * 1024)
        } else {
            RefreshBudget(20, 50L * 1024 * 1024, 0, 0)
        }
        val results = sources.map { (source, pipeline) ->
            sourceRunner.refresh(source, pipeline, foreground, force, budget)
        }
        val failures = results.mapNotNull { it.failure }
        val report = RefreshReport(
            sourcesVisited = results.size,
            sourcesSkipped = results.count(SourceRefreshResult::skipped),
            discovered = results.sumOf(SourceRefreshResult::discovered),
            summariesStored = results.sumOf(SourceRefreshResult::summariesStored),
            bodiesStored = results.sumOf(SourceRefreshResult::bodiesStored),
            rejected = results.sumOf(SourceRefreshResult::rejected),
            failures = failures
        )
        Result.success(report)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    /**
     * Reserves the publisher's daily allowance and walks up to [maxPages] older
     * pages. Sources rotate by their last archive run so the per-run cap cannot
     * starve the tail of the list.
     */
    suspend fun archive(
        language: String?,
        sourceIds: Set<String>? = null,
        reason: ArchiveReason,
        foreground: Boolean,
        maxPages: Int = 2
    ): Result<ArchiveReport> = try {
        val now = clock.nowMillis()
        val day = (now / DAY_MILLIS).toInt()
        val candidates = sourceRepository.bundle().sources
            .filter { sourceIds == null || it.id in sourceIds }
            .flatMap { source -> source.languages.map { source to it } }
            .filter { (_, pipeline) -> language == null || pipeline.language == language }
        val lastRuns = candidates.associate { (source, pipeline) ->
            stateKey(source.id, pipeline.language) to
                (
                    database.sourceStateDao().get(
                        source.id,
                        pipeline.language
                    )?.archiveLastRunAt ?: 0L
                    )
        }
        val sources = candidates.sortedBy { (source, pipeline) ->
            lastRuns[stateKey(source.id, pipeline.language)] ?: 0L
        }
        var inserted = 0
        var visited = 0
        var skipped = 0
        var repaired = 0
        var pending = 0
        for ((source, pipeline) in sources) {
            if (!database.sourceQuotaDao().tryReserve(source.id, day, DAILY_PAGE_LIMIT)) {
                skipped++
                continue
            }
            visited++
            var page = 0
            while (page < maxPages) {
                if (!foreground && !stillSelected(source.id, pipeline.language, language)) break
                page++
                val result = archiveRunner.archive(
                    source = source,
                    language = pipeline,
                    reason = reason,
                    foreground = foreground
                )
                inserted += result.inserted
                if (reason == ArchiveReason.Gap) {
                    when (result.gapState) {
                        "repaired" -> repaired++
                        "pending" -> pending++
                    }
                }
                val done = result.stop != ArchiveStop.None ||
                    (reason == ArchiveReason.Gap && result.gapState != "pending")
                if (done) break
            }
        }
        Result.success(
            ArchiveReport(
                sourcesVisited = visited,
                sourcesSkipped = skipped,
                inserted = inserted,
                gapsRepaired = repaired,
                gapsPending = pending
            )
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    /** True when a refresh found a hole that archive work has not closed yet. */
    suspend fun hasPendingGap(language: String): Boolean =
        database.sourceStateDao().snapshot().any {
            it.language == language && it.gapState == "pending"
        }

    suspend fun sourceConfigs(sourceIds: Set<String>): List<SourceConfig> =
        sourceRepository.bundle().sources.filter { sourceIds.isEmpty() || it.id in sourceIds }

    suspend fun configuredLanguages(): List<Pair<SourceConfig, SourceLanguage>> =
        sourceRepository.bundle().sources.flatMap { source ->
            source.languages.map { source to it }
        }

    fun nowMillis(): Long = clock.nowMillis()

    /**
     * A background page is dropped when the reader deselects the publisher or
     * switches language while an earlier page is still running.
     */
    private suspend fun stillSelected(
        sourceId: String,
        pipelineLanguage: String,
        requestedLanguage: String?
    ): Boolean {
        val current = settings.current()
        if (requestedLanguage != null && current.language != null &&
            current.language != requestedLanguage
        ) {
            return false
        }
        val chosen = current.sourcesFor(pipelineLanguage) ?: return true
        return sourceId in chosen
    }

    private fun stateKey(sourceId: String, language: String): String =
        "$sourceId/$language"

    private companion object {
        const val DAY_MILLIS = 24 * 60 * 60_000L
        const val DAILY_PAGE_LIMIT = 30
    }
}

/** Outcome of one archive pass across the selected publishers. */
data class ArchiveReport(
    val sourcesVisited: Int,
    val sourcesSkipped: Int,
    val inserted: Int,
    val gapsRepaired: Int,
    val gapsPending: Int
)
