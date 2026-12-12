package xyz.navinda.ceylonnews.data.repository

import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.config.ArchiveType
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage

/** Which discovery transports a foreground pass includes. */
enum class BrowserDiscovery { Include, Exclude, Only }

/** Runs source discovery before a bounded batch of article-body requests. */
@Singleton
class RefreshCoordinator @Inject internal constructor(
    private val sourceRepository: SourceRepository,
    private val sourceRunner: SourceRefreshRunner,
    private val archiveRunner: SourceArchiveRunner,
    private val database: CnDatabase,
    private val settings: SettingsRepository,
    private val clock: Clock
) : FeedRefreshOperations {
    override suspend fun refresh(
        language: String?,
        sourceIds: Set<String>?,
        foreground: Boolean,
        force: Boolean,
        includeBodies: Boolean,
        browserDiscovery: BrowserDiscovery,
        onSourceFinished: ((done: Int, total: Int) -> Unit)?
    ): Result<RefreshReport> = try {
        val sources = sourceRepository.bundle().sources
            .filter { sourceIds == null || it.id in sourceIds }
            .flatMap { source -> source.languages.map { source to it } }
            .filter { (_, pipeline) ->
                language == null || pipeline.language == language
            }
            .filter { (_, pipeline) ->
                when (browserDiscovery) {
                    BrowserDiscovery.Include -> true
                    BrowserDiscovery.Exclude -> !pipeline.discovery.browser
                    BrowserDiscovery.Only -> pipeline.discovery.browser
                }
            }
        val budget = if (foreground) {
            RefreshBudget(12, 25L * 1024 * 1024, 3, 15L * 1024 * 1024)
        } else {
            RefreshBudget(20, 50L * 1024 * 1024, 0, 0)
        }
        val results = withContext(Dispatchers.Default) {
            if (!includeBodies && browserDiscovery == BrowserDiscovery.Exclude &&
                sources.size > 1
            ) {
                refreshInParallel(
                    sources,
                    foreground,
                    force,
                    budget,
                    includeBodies,
                    onSourceFinished
                )
            } else {
                refreshInOrder(sources, foreground, force, budget, includeBodies, onSourceFinished)
            }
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
        if (report.completeFailure) {
            Result.failure(RefreshFailedException(report))
        } else {
            Result.success(report)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private suspend fun refreshInOrder(
        sources: List<Pair<SourceConfig, SourceLanguage>>,
        foreground: Boolean,
        force: Boolean,
        budget: RefreshBudget,
        includeBodies: Boolean,
        onSourceFinished: ((done: Int, total: Int) -> Unit)?
    ): List<SourceRefreshResult> = sources.mapIndexed { index, (source, pipeline) ->
        sourceRunner.refresh(
            source,
            pipeline,
            foreground,
            force,
            budget,
            includeBodies
        ).also {
            onSourceFinished?.invoke(index + 1, sources.size)
        }
    }

    private suspend fun refreshInParallel(
        sources: List<Pair<SourceConfig, SourceLanguage>>,
        foreground: Boolean,
        force: Boolean,
        budget: RefreshBudget,
        includeBodies: Boolean,
        onSourceFinished: ((done: Int, total: Int) -> Unit)?
    ): List<SourceRefreshResult> = coroutineScope {
        val gate = Semaphore(FOREGROUND_CONCURRENCY)
        val done = AtomicInteger(0)
        sources.map { (source, pipeline) ->
            async {
                gate.withPermit {
                    sourceRunner.refresh(
                        source,
                        pipeline,
                        foreground,
                        force,
                        budget,
                        includeBodies
                    ).also {
                        onSourceFinished?.invoke(done.incrementAndGet(), sources.size)
                    }
                }
            }
        }.awaitAll()
    }

    /**
     * Reserves the publisher's daily allowance and walks up to [maxPages] older
     * pages from [maxSources] publishers. Sources rotate by their last archive
     * run so one scroll of the feed cannot drain the whole catalog at once.
     */
    override suspend fun archive(
        language: String?,
        sourceIds: Set<String>?,
        reason: ArchiveReason,
        foreground: Boolean,
        maxPages: Int,
        maxSources: Int
    ): Result<ArchiveReport> = try {
        require(maxPages > 0) { "archive_page_limit_invalid" }
        require(maxSources > 0) { "archive_source_limit_invalid" }
        val now = clock.nowMillis()
        val day = (now / DAY_MILLIS).toInt()
        val candidates = sourceRepository.bundle().sources
            .filter { sourceIds == null || it.id in sourceIds }
            .flatMap { source -> source.languages.map { source to it } }
            .filter { (_, pipeline) -> language == null || pipeline.language == language }
            .filter { (_, pipeline) -> pipeline.archive.type != ArchiveType.None }
        val states = candidates.associate { (source, pipeline) ->
            stateKey(source.id, pipeline.language) to
                database.sourceStateDao().get(source.id, pipeline.language)
        }
        val available = candidates.filterNot { (source, pipeline) ->
            val state = states[stateKey(source.id, pipeline.language)]
            reason != ArchiveReason.Gap &&
                state?.depthExhausted == true &&
                state.archiveConfigHash == archiveRunner.configHash(pipeline.archive)
        }
        val sources = available
            .sortedBy { (source, pipeline) ->
                states[stateKey(source.id, pipeline.language)]?.archiveLastRunAt ?: 0L
            }
            .take(maxSources)
        var inserted = 0
        var visited = 0
        var skipped = candidates.size - available.size
        var blocked = 0
        var repaired = 0
        var pending = 0
        var allStopped = true
        for ((source, pipeline) in sources) {
            var visitedSource = false
            var page = 0
            var sourceStopped = false
            val sourcePages = minOf(maxPages, pipeline.archive.maxPagesPerRun)
            while (page < sourcePages) {
                if (!foreground && !stillSelected(source.id, pipeline.language, language)) {
                    blocked++
                    allStopped = false
                    sourceStopped = true
                    break
                }
                if (!database.sourceQuotaDao().tryReserve(source.id, day, DAILY_PAGE_LIMIT)) {
                    if (!visitedSource) skipped++
                    blocked++
                    allStopped = false
                    sourceStopped = true
                    break
                }
                visitedSource = true
                page++
                val result = withContext(Dispatchers.Default) {
                    archiveRunner.archive(
                        source = source,
                        language = pipeline,
                        reason = reason,
                        foreground = foreground
                    )
                }
                inserted += result.inserted
                if (reason == ArchiveReason.Gap) {
                    when (result.gapState) {
                        "repaired" -> repaired++
                        "pending" -> pending++
                    }
                }
                val terminal = result.stop in TERMINAL_STOPS
                if (terminal || (reason == ArchiveReason.Gap && result.gapState != "pending")) {
                    sourceStopped = true
                    break
                }
            }
            if (visitedSource) visited++
            if (!sourceStopped) allStopped = false
        }
        val exhausted = available.isEmpty() ||
            (visited == available.size && blocked == 0 && allStopped)
        Result.success(
            ArchiveReport(
                sourcesVisited = visited,
                sourcesSkipped = skipped,
                inserted = inserted,
                gapsRepaired = repaired,
                gapsPending = pending,
                exhausted = exhausted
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
        const val FOREGROUND_CONCURRENCY = 4
        val TERMINAL_STOPS = setOf(
            ArchiveStop.Overlap,
            ArchiveStop.NoNewUrls,
            ArchiveStop.AgeLimit
        )
    }
}

/** Outcome of one archive pass across the selected publishers. */
data class ArchiveReport(
    val sourcesVisited: Int,
    val sourcesSkipped: Int,
    val inserted: Int,
    val gapsRepaired: Int,
    val gapsPending: Int,
    val exhausted: Boolean
)
