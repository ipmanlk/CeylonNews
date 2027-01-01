package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogState
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.StoredPipelineRow
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.HistoryKind
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.WalkList
import xyz.navinda.ceylonnews.ingest.timeline.WalkSource

/** The choices that decide which feed a screen shows. */
internal data class FeedIdentity(
    val screen: FeedScreen,
    val language: String,
    val sourceId: String?,
    val selection: Set<String>,
    val hideRead: Boolean
)

/** A request after the catalog and the user's settings have been applied. */
internal data class ResolvedFeed(
    val identity: FeedIdentity,
    val displayIds: Set<String>,
    val extraDisplayIds: Set<String>,
    val sources: List<WalkSource>,
    val allPipelines: Boolean,
    val queryPipelines: List<String>
)

/**
 * Resolves a feed request against the catalog, stored pipelines and user settings.
 * Selection entries are publisher source ids; a pipeline id also matches its source.
 */
internal class FeedSources(private val database: NewsDatabase, private val clock: Clock) {
    private val feed = database.feedDao()
    private val coverage = CoverageStore(database)
    private val pipelineDao = database.pipelineDao()
    private val coverageDao = database.coverageDao()

    suspend fun resolve(
        state: CatalogState,
        user: UserSettings,
        request: FeedRequest
    ): ResolvedFeed {
        val language = request.language ?: user.language
            ?: state.languages.firstOrNull() ?: "en"
        val sourceId = request.sourceId?.takeIf { it.isNotBlank() }
        val selected = when {
            request.screen == FeedScreen.SOURCE && sourceId != null -> setOf(sourceId)
            request.selectedSources != null -> request.selectedSources
            else -> user.sourcesFor(language, state.recommended).orEmpty()
        }.filter { it.isNotBlank() }.toSet()
        val hideRead = request.hideRead ?: user.hideRead
        val identity = FeedIdentity(request.screen, language, sourceId, selected, hideRead)
        val stored = feed.storedPipelineRows(language)
        val catalogPipelines = state.pipelinesIn(language)
            .filter { matches(it.id, it.sourceId, selected) }
        val storedRows = stored.filter { matches(it.pipelineId, it.sourceId, selected) }
        val extra =
            storedRows.map { it.pipelineId }.toSet() - catalogPipelines.map { it.id }.toSet()
        val displayIds =
            catalogPipelines.map { it.id }.toSet() + storedRows.map { it.pipelineId }.toSet()
        val allPipelines = selected.isEmpty()
        val queryPipelines = if (allPipelines) {
            listOf("")
        } else {
            displayIds.sorted().ifEmpty {
                listOf("")
            }
        }
        val rows = pipelineRows(catalogPipelines.map { it.id })
        val sources = joinedWhenAlone(
            catalogPipelines.map { pipeline -> sourceOf(pipeline, rows[pipeline.id]) }
        )
        return ResolvedFeed(
            identity = identity,
            displayIds = displayIds,
            extraDisplayIds = extra,
            sources = sources,
            allPipelines = allPipelines,
            queryPipelines = queryPipelines
        )
    }

    /**
     * Home does not wait for sources whose older stories are slow to read. When the feed
     * holds no faster source, nothing is held back, so the slow ones load their older stories.
     */
    private fun joinedWhenAlone(sources: List<WalkSource>): List<WalkSource> {
        if (sources.any { it.historyKind == HistoryKind.FULL }) return sources
        return sources.map { source ->
            if (source.historyKind == HistoryKind.COSTLY) {
                source.copy(historyKind = HistoryKind.FULL, joinsHome = true)
            } else {
                source
            }
        }
    }

    private fun matches(pipelineId: String, sourceId: String, selected: Set<String>): Boolean =
        selected.isEmpty() || pipelineId in selected || sourceId in selected

    private suspend fun pipelineRows(ids: List<String>): Map<String, PipelineEntity> {
        if (ids.isEmpty()) return emptyMap()
        return pipelineDao.byIds(ids).associateBy { it.id }
    }

    private suspend fun sourceOf(
        pipeline: CatalogPipeline,
        row: PipelineEntity?
    ): WalkSource {
        val recipe = pipeline.recipe
        val pages = recipe?.history as? History.Pages
        val rules = if (recipe != null && pages != null && pipeline.fetches) {
            historyRules(recipe)
        } else {
            null
        }
        val kind = when {
            rules == null || pages == null -> HistoryKind.NONE
            pages.joinsHome -> HistoryKind.FULL
            else -> HistoryKind.COSTLY
        }
        val lists = if (kind == HistoryKind.NONE || pages == null || rules == null) {
            emptyList()
        } else {
            pages.lists.map { entry ->
                val listCoverage = coverage.loadList(pipeline.id, entry.id)
                WalkList(
                    id = entry.id,
                    rules = rules,
                    coverage = listCoverage,
                    coveredForSession = coveredForSession(
                        pipeline.id,
                        listCoverage,
                        row?.lastOkAt
                    )
                )
            }
        }
        val host = recipe?.site?.domains?.firstOrNull() ?: pipeline.sourceId
        return WalkSource(
            id = pipeline.id,
            name = pipeline.sourceName,
            host = host,
            historyKind = kind,
            joinsHome = pages?.joinsHome ?: true,
            lastOkAt = row?.lastOkAt?.let(Instant::ofEpochMilli),
            lists = lists
        )
    }

    /**
     * A list joined in the last half hour whose newest coverage predates the last
     * successful refresh counts as covered for this session when latest has not moved.
     */
    private suspend fun coveredForSession(
        pipelineId: String,
        list: ListCoverage,
        lastOkAt: Long?
    ): Boolean {
        val top = list.top ?: return false
        val okAt = lastOkAt ?: return false
        val newest = top.newestAt
        if (newest >= Instant.ofEpochMilli(okAt)) return false
        val updated = coverageDao.updatedAt(pipelineId, list.listId) ?: return false
        val age = clock.nowMillis() - updated
        if (age < 0 || age > HALF_HOUR_MILLIS) return false
        return !feed.hasLatestAfter(pipelineId, newest.toEpochMilli())
    }

    private companion object {
        const val HALF_HOUR_MILLIS = 30 * 60_000L
    }
}
