package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.generation
import xyz.navinda.ceylonnews.data.catalog.saveIfCurrent
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.SaveAnswer
import xyz.navinda.ceylonnews.ingest.timeline.WalkSaver

/**
 * The walker's saver on the refresh service's saving path. It stores the step's items
 * even when another writer already moved the list, in which case it reports the
 * coverage that won. Every write checks the pipeline generation, so a recipe change
 * mid-scroll cannot leave old results behind.
 */
class DatabaseWalkSaver(
    private val database: NewsDatabase,
    private val catalog: CatalogStore,
    private val clock: Clock,
    rawCopies: RawCopyStore? = null
) : WalkSaver {
    private val coverage = CoverageStore(database)
    private val saver = ListSaver(database, clock::nowMillis, rawCopies)
    private val capturedGenerations = ConcurrentHashMap<String, Long>()

    override suspend fun coverage(pipelineId: String, listId: String): ListCoverage? {
        capturedGenerations[pipelineId] = catalog.generation(pipelineId)
        return if (database.coverageDao().rangeCount(pipelineId, listId) == 0) {
            null
        } else {
            coverage.loadList(pipelineId, listId)
        }
    }

    override suspend fun save(
        pipelineId: String,
        listId: String,
        from: ListCoverage,
        coverage: ListCoverage,
        items: List<Item>
    ): SaveAnswer {
        // A step reads coverage once and may save several times, so the captured value stays
        // until the next read: a recipe change between two saves must refuse the second.
        val generation = capturedGenerations[pipelineId] ?: catalog.generation(pipelineId)
        val info = storyInfo(pipelineId)
        val now = Instant.ofEpochMilli(clock.nowMillis())
        val fromTop = from.top
        val savedTop = coverage.top
        val origin = if (fromTop == null) {
            StoryOrigin.LATEST
        } else if (savedTop != null && savedTop.newestAt > fromTop.newestAt) {
            StoryOrigin.LATEST
        } else {
            StoryOrigin.HISTORY
        }
        val plan = ListSavePlan(
            info = info,
            pages = listOf(PageItems(items, now)),
            origin = origin,
            now = now,
            recipe = catalog.state.value?.pipeline(pipelineId)?.recipe,
            coverage = listOf(CoverageWrite.Replace(listId, coverage)),
            from = mapOf(listId to from),
            announceBefore = null,
            announceCutoff = null
        )
        val prepared = saver.prepare(plan)
        val answer = try {
            catalog.saveIfCurrent(pipelineId, generation) {
                saver.save(plan, prepared)
            }
        } catch (error: Throwable) {
            prepared.discardAll()
            throw error
        }
        if (answer == null) {
            prepared.discardAll()
            return SaveAnswer.Changed(currentCoverage(pipelineId, listId))
        }
        prepared.commitCleanup()
        return if (listId in answer.changed) {
            SaveAnswer.Changed(currentCoverage(pipelineId, listId))
        } else {
            SaveAnswer.Saved
        }
    }

    private suspend fun currentCoverage(pipelineId: String, listId: String): ListCoverage =
        if (database.coverageDao().rangeCount(pipelineId, listId) == 0) {
            ListCoverage(listId, emptyList())
        } else {
            coverage.loadList(pipelineId, listId)
        }

    private fun storyInfo(pipelineId: String): PipelineStoryInfo {
        val pipeline = catalog.state.value?.pipeline(pipelineId)
        return pipeline?.storyInfo() ?: fallbackInfo(pipelineId)
    }
}

/** The story fields a catalog pipeline supplies. */
internal fun CatalogPipeline.storyInfo(): PipelineStoryInfo = PipelineStoryInfo(
    pipelineId = id,
    sourceId = sourceId,
    sourceName = sourceName,
    language = language,
    articleHash = hashes?.article
)

/** The story fields read from a pipeline id when the catalog is not loaded yet. */
internal fun fallbackInfo(pipelineId: String): PipelineStoryInfo = PipelineStoryInfo(
    pipelineId = pipelineId,
    sourceId = pipelineId.substringBefore('/', pipelineId),
    sourceName = pipelineId.substringBefore('/', pipelineId),
    language = pipelineId.substringAfter('/', ""),
    articleHash = null
)

/** The zone a recipe's dates use, or the publisher default when it names none. */
internal fun recipeZone(recipe: xyz.navinda.ceylonnews.ingest.recipe.Recipe): ZoneId =
    runCatching { ZoneId.of(recipe.site.timezone) }.getOrDefault(ZoneOffset.UTC)
