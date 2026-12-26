package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.fetch.DailyHistoryGate
import xyz.navinda.ceylonnews.data.fetch.DatabaseDailyHistoryStore
import xyz.navinda.ceylonnews.data.store.FeedSql
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredStoryRow
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.StoredStories
import xyz.navinda.ceylonnews.ingest.timeline.StoredStory
import xyz.navinda.ceylonnews.ingest.timeline.WalkPages
import xyz.navinda.ceylonnews.ingest.timeline.WalkSource

/**
 * The walker's page source on the app's list runner. A single newest list keeps the
 * validators stored beside its pipeline; several newest lists have no single validator
 * slot, so they are fetched fresh. A list that answers `304` without a stored range
 * asks for a fresh fetch, which drops the validators first.
 */
class DatabaseWalkPages(
    private val lists: ListRunner,
    private val catalog: CatalogStore,
    private val database: NewsDatabase,
    clock: Clock = Clock { System.currentTimeMillis() }
) : WalkPages {
    private val pipelines = database.pipelineDao()
    private val historyGate = DailyHistoryGate(DatabaseDailyHistoryStore(database), clock)

    override suspend fun newest(
        source: WalkSource,
        listId: String,
        fresh: Boolean
    ): ListResult {
        val pipeline = catalog.state.value?.pipeline(source.id)
            ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "recipe_missing")
        val recipe = pipeline.recipe
            ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "recipe_missing")
        if (fresh) {
            pipelines.clearValidators(source.id)
        }
        val validators = if (fresh) {
            null
        } else {
            validatorsFor(source.id, recipe, listId)
        }
        return lists.latest(
            recipe = recipe,
            sourceId = pipeline.sourceId,
            validators = validators,
            lane = Lane.SCROLL,
            listId = listId,
            budget = RunBudget.unlimited(),
            pipelineId = pipeline.id
        )
    }

    override suspend fun history(
        source: WalkSource,
        listId: String,
        cursor: Cursor?
    ): ListResult {
        val state = catalog.state.value
            ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "recipe_missing")
        val pipeline = state.pipeline(source.id)
            ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "recipe_missing")
        val recipe = pipeline.recipe
            ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "recipe_missing")
        val refused = historyGate.check(
            host = source.host,
            sourceId = pipeline.sourceId,
            limit = state.policy.historyPerDay
        )
        if (refused != null) return refused
        return lists.history(
            recipe = recipe,
            sourceId = pipeline.sourceId,
            cursor = cursor,
            lane = Lane.SCROLL,
            listId = listId,
            budget = RunBudget.unlimited(),
            pipelineId = pipeline.id
        )
    }

    /**
     * The stored validators of a pipeline, only when its recipe asks for one newest
     * list. Two newest lists cannot share the single validator slot the table keeps.
     */
    private suspend fun validatorsFor(
        pipelineId: String,
        recipe: Recipe,
        listId: String
    ): Validators? {
        val targets = latestTargets(recipe)
        if (targets.size != 1 || targets.first().listId != listId) return null
        val row = pipelines.byId(pipelineId) ?: return null
        return storedValidators(row)
    }
}

/**
 * The stored stories a feed session reads. Walks use indexed count and lookup queries
 * instead of loading every row of a pipeline on every round.
 */
class DatabaseStoredStories(private val database: NewsDatabase) : StoredStories {
    private val feed = database.feedDao()

    override suspend fun snapshotRow(): Long = database.articleDao().maxRowId() ?: 0

    override suspend fun stories(pipelines: Set<String>): List<StoredStory> {
        if (pipelines.isEmpty()) return emptyList()
        return feed.readStories(pipelines.toList()).map { row -> row.toStoredStory() }
    }

    override suspend fun visibleCount(
        pipelines: Set<String>,
        olderThan: Instant,
        atOrOlderThan: Instant?,
        snapshotRow: Long,
        held: Set<Long>,
        hideRead: Boolean,
        readBefore: Instant
    ): Int {
        if (pipelines.isEmpty()) return 0
        val heldText = FeedSql.heldText(held)
        val horizon = olderThan.toSqlBound()
        val maxSortAt = atOrOlderThan?.toSqlBound()
        val readBound = readBefore.toSqlBound()
        var total = 0
        for (pipeline in pipelines) {
            total += feed.countStored(
                pipelineId = pipeline,
                snapshotRow = snapshotRow,
                held = heldText,
                horizon = horizon,
                maxSortAt = maxSortAt,
                hideRead = if (hideRead) 1 else 0,
                readBefore = readBound
            )
        }
        return total
    }

    override suspend fun rankedStory(
        pipelines: Set<String>,
        olderThan: Instant,
        atOrOlderThan: Instant?,
        rank: Int,
        snapshotRow: Long,
        held: Set<Long>,
        hideRead: Boolean,
        readBefore: Instant
    ): StoredStory? {
        if (rank < 0 || pipelines.isEmpty()) return null
        val heldText = FeedSql.heldText(held)
        val horizon = olderThan.toSqlBound()
        val maxSortAt = atOrOlderThan?.toSqlBound()
        val readBound = readBefore.toSqlBound()
        val limit = rank + 1
        if (pipelines.size == 1) {
            val row = feed.rankedStored(
                pipelineId = pipelines.first(),
                snapshotRow = snapshotRow,
                held = heldText,
                horizon = horizon,
                maxSortAt = maxSortAt,
                hideRead = if (hideRead) 1 else 0,
                readBefore = readBound,
                limit = limit
            ).getOrNull(rank)
            return row?.toStoredStory()
        }
        val candidates = mutableListOf<StoredStory>()
        for (pipeline in pipelines) {
            candidates += feed.rankedStored(
                pipelineId = pipeline,
                snapshotRow = snapshotRow,
                held = heldText,
                horizon = horizon,
                maxSortAt = maxSortAt,
                hideRead = if (hideRead) 1 else 0,
                readBefore = readBound,
                limit = limit
            ).map { it.toStoredStory() }
        }
        return candidates.sortedWith(
            compareByDescending<StoredStory> { it.sortAt }.thenByDescending { it.rowId }
        ).getOrNull(rank)
    }

    override suspend fun arrivalsAfter(
        pipelines: Set<String>,
        afterRow: Long,
        upToRow: Long,
        horizon: Instant
    ): List<StoredStory> {
        if (pipelines.isEmpty() || upToRow <= afterRow) return emptyList()
        return feed.arrivals(
            pipelineIds = pipelines.toList(),
            afterRow = afterRow,
            upToRow = upToRow,
            horizon = horizon.toSqlBound()
        ).map { it.toStoredStory() }
    }

    override suspend fun latestRows(pipelines: Set<String>, rows: Set<Long>): Set<Long> {
        if (pipelines.isEmpty() || rows.isEmpty()) return emptySet()
        return feed.latestHeld(pipelines.toList(), FeedSql.heldText(rows)).toSet()
    }
}

private fun StoredStoryRow.toStoredStory(): StoredStory = StoredStory(
    rowId = rowId,
    pipelineId = pipelineId,
    key = url,
    sortAt = Instant.ofEpochMilli(sortAt),
    firstReadAt = firstReadAt?.let(Instant::ofEpochMilli),
    latest = origin == "latest"
)
