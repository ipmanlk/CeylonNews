package xyz.navinda.ceylonnews.sources.tools

import java.io.PrintStream
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.DateStep
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.HistoryList
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.HistoryPager
import xyz.navinda.ceylonnews.ingest.timeline.HistoryRules
import xyz.navinda.ceylonnews.ingest.timeline.HistoryStep
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.StepProblem
import xyz.navinda.ceylonnews.ingest.timeline.StepStatus
import xyz.navinda.ceylonnews.ingest.timeline.TimedStory
import xyz.navinda.ceylonnews.ingest.timeline.recordHistory

/**
 * Walks one pipeline's older-story lists as the app does, then checks the raw pages
 * against what the recipe and the publisher promised. The app's own runner and
 * `recordHistory` decide coverage; the raw pages separately show order, dates,
 * repeats, the end and every `covers` claim.
 */
internal data class LatestAnswer(
    val label: String,
    val listId: String,
    val result: ListResult,
    val items: List<Item>,
    val covers: List<String>
)

internal data class ListWalk(
    val listId: String,
    val pageOne: WalkPage,
    val latest: LatestAnswer?,
    val status: StepStatus?,
    val kept: List<WalkPage>,
    val olderPages: Int,
    val walked: Boolean
)

internal class WalkCommand(
    private val catalog: PipelineCatalog,
    private val out: PrintStream = System.out
) {
    suspend fun run(
        id: String,
        pages: Int = 3,
        client: (Interceptor) -> OkHttpClient = ::liveClient,
        clock: Clock = Clock.systemUTC(),
        skipGaps: Boolean = false
    ): Boolean {
        val pipeline = catalog.load(id)
        return runPipeline(pipeline, pages, client, clock, skipGaps)
    }

    suspend fun runPipeline(
        pipeline: ToolPipeline,
        pages: Int = 3,
        client: (Interceptor) -> OkHttpClient = ::liveClient,
        clock: Clock = Clock.systemUTC(),
        skipGaps: Boolean = false
    ): Boolean {
        out.println(
            "pipeline ${pipeline.id} - ${pipeline.name} " +
                "(${pipeline.language}, ${pipeline.state})"
        )
        pipeline.reason?.let { out.println("  reason: $it") }
        if (pipeline.needsBrowser) {
            out.println("  needs a phone: this recipe uses the browser")
            return true
        }
        val recipe = pipeline.recipe
        val history = recipe.history as? History.Pages
        if (history == null) {
            out.println("  no older-story list; nothing to walk")
            return true
        }
        if (pages < 1) {
            out.println("  PAGES must be at least 1")
            return false
        }
        out.println("  walks $pages older page(s) of ${history.lists.size} list(s)")
        val recorder = TraceRecorder()
        val engine = ToolEngine(pipeline, client(recorder), clock, skipGaps = skipGaps)
        val failures = mutableListOf<String>()

        val latestAnswers = readLatest(recipe, pipeline.sourceId, engine, failures)
        val walks = history.lists.map { list ->
            walkList(
                recipe = recipe,
                pipeline = pipeline,
                history = history,
                list = list,
                latestAnswers = latestAnswers,
                pages = pages,
                engine = engine,
                clock = clock,
                failures = failures
            )
        }
        for (walk in walks) {
            reportRaw(history, walk, failures, out)
        }
        reportCovers(recipe, latestAnswers, walks, failures, out)

        if (failures.isEmpty()) {
            out.println()
            out.println("PASS ${pipeline.id}")
        } else {
            out.println()
            out.println("FAIL ${pipeline.id}: ${failures.first()}")
            if (failures.size > 1) {
                out.println("${failures.size} checks failed:")
                failures.forEach { out.println("  $it") }
            }
        }
        return failures.isEmpty()
    }

    private fun latestListIds(recipe: Recipe): List<String> = when (val latest = recipe.latest) {
        is Listing.Own -> latest.lists?.map { it.id } ?: listOf("main")

        is Listing.SameAsHistory ->
            (recipe.history as? History.Pages)?.lists?.map { it.id } ?: listOf("main")
    }

    private suspend fun readLatest(
        recipe: Recipe,
        sourceId: String,
        engine: ToolEngine,
        failures: MutableList<String>
    ): List<LatestAnswer> {
        val latest = recipe.latest as? Listing.Own ?: return emptyList()
        val answers = mutableListOf<LatestAnswer>()
        for (listId in latestListIds(recipe)) {
            val label = "latest ($listId)"
            val budget = RunBudget(4, 8L * 1024 * 1024)
            val result = engine.list.latest(
                recipe,
                sourceId,
                lane = Lane.BACKGROUND,
                listId = listId,
                budget = budget
            )
            val covers = latest.lists?.firstOrNull { it.id == listId }?.covers
                ?: if (latest.lists == null) latest.covers else emptyList()
            when (result) {
                is ListResult.Page -> {
                    val page = walkPage("$label page 1", result)
                    out.println(
                        "  app $label: ${page.answerItems} entries, " +
                            "${page.stories.size} shown, ${page.rejected} rejected"
                    )
                    answers += LatestAnswer(label, listId, result, result.items, covers)
                }

                else -> failures += "$label: ${listFailure(result)}"
            }
        }
        return answers
    }

    private suspend fun walkList(
        recipe: Recipe,
        pipeline: ToolPipeline,
        history: History.Pages,
        list: HistoryList,
        latestAnswers: List<LatestAnswer>,
        pages: Int,
        engine: ToolEngine,
        clock: Clock,
        failures: MutableList<String>
    ): ListWalk {
        val listId = list.id
        val latest = latestAnswers.firstOrNull { listId in it.covers }
        val pageOneResult = engine.list.history(
            recipe,
            pipeline.sourceId,
            cursor = null,
            lane = Lane.BACKGROUND,
            listId = listId,
            budget = RunBudget(4, 8L * 1024 * 1024)
        )
        val pageOneLabel = if (history.pager is Pager.Segments) {
            cursorLabel(Cursor.Segments(null, 0))
        } else {
            pageOneCursor(history, (pageOneResult as? ListResult.Page)?.next)
                ?.let(::cursorLabel) ?: "newest page"
        }
        if (pageOneResult !is ListResult.Page) {
            failures += "history $listId: ${listFailure(pageOneResult)}"
            return ListWalk(
                listId,
                walkPage(
                    pageOneLabel,
                    ListResult.Page(
                        items = emptyList(),
                        next = null,
                        end = null,
                        validators = null,
                        answerNow = clock.instant()
                    )
                ),
                latest = latest,
                status = null,
                kept = emptyList(),
                olderPages = 0,
                walked = false
            )
        }
        val pageOne = walkPage(pageOneLabel, pageOneResult)
        val coverageSource = latest?.items ?: pageOneResult.items
        val startedAt = clock.instant()
        val end = (latest?.result as? ListResult.Page)?.end ?: pageOneResult.end
        val coverage = ListCoverage(listId).recordLatest(
            startedAt,
            timed(coverageSource),
            Duration.ofMinutes(history.orderSlackMinutes.toLong()),
            end
        )
        val top = coverage.top
        if (top == null) {
            failures += "history $listId: the newest page has no dated stories to prove coverage"
            return ListWalk(
                listId = listId,
                pageOne = pageOne,
                latest = latest,
                status = null,
                kept = emptyList(),
                olderPages = 0,
                walked = false
            )
        }
        out.println(
            "  app history ($listId): $pageOneLabel gives range " +
                "${top.newestAt} down to ${top.oldestAt}"
        )
        val pageSize = maxOf(pageOneResult.answerItems, pageOneResult.items.size, 1)
        val rules = historyRules(history, recipe, pageSize)
        val storedAhead = coverageSource.count { item ->
            item.time?.at?.let { it >= top.oldestAt } == true
        }
        val requestLimit = ROUND_REQUESTS
        val raw = mutableListOf<RawPage>()
        var current = coverage
        var step: HistoryStep? = null
        for (round in 1..(pages * 3)) {
            val before = current.top?.oldestAt
            val previousCoverage = current
            val result = recordHistory(
                current,
                rules,
                startedAt,
                storedAhead,
                requestLimit = requestLimit
            ) { cursor ->
                val answer = engine.list.history(
                    recipe,
                    pipeline.sourceId,
                    cursor = cursor,
                    lane = Lane.BACKGROUND,
                    listId = listId,
                    budget = RunBudget(4, 8L * 1024 * 1024)
                )
                val label = cursorLabel(cursor)
                if (answer is ListResult.Page) {
                    val page = walkPage(label, answer)
                    raw += RawPage(cursor, raw.size, page)
                    out.println(
                        "  app history ($listId) $label: ${page.answerItems} entries, " +
                            "${page.stories.size} shown, ${page.rejected} rejected"
                    )
                } else {
                    out.println("  app history ($listId) $label: ${listFailure(answer)}")
                }
                answer
            }
            step = result
            current = result.coverage
            when (val status = result.status) {
                is StepStatus.Ended -> break

                is StepStatus.SetAside -> {
                    if (status.problem == StepProblem.UNFINISHED) {
                        if (result.coverage == previousCoverage) break
                    } else {
                        failures +=
                            "history $listId: ${status.problem.name.lowercase()} " +
                            "${status.detail.orEmpty()} after ${raw.size} page(s)"
                        break
                    }
                }

                StepStatus.More -> {
                    if (current.top?.oldestAt == before) break
                }
            }
            if (raw.count { it.page.label != pageOneLabel } >= pages) break
        }
        val finished = requireNotNull(step)
        val kept = dropReread(orderRaw(raw), pageOneLabel)
        reportStep(listId, finished.status, finished.coverage, kept.size, out)
        return ListWalk(
            listId = listId,
            pageOne = pageOne,
            latest = latest,
            status = finished.status,
            kept = kept,
            olderPages = kept.size,
            walked = true
        )
    }

    private data class RawPage(val cursor: Cursor, val encounter: Int, val page: WalkPage)

    /** Puts every page once in the order the pager reads it, newest first. */
    private fun orderRaw(pages: Collection<RawPage>): List<WalkPage> =
        pages.sortedWith(
            compareBy<RawPage> { rank(it.cursor).first }
                .thenBy { rank(it.cursor).second }
                .thenBy { it.encounter }
        ).map { it.page }

    private fun rank(cursor: Cursor): Pair<Int, Long> = when (cursor) {
        is Cursor.Page -> 0 to cursor.page.toLong()
        is Cursor.Offset -> 0 to cursor.offset.toLong()
        is Cursor.Time -> 1 to -cursor.before.toEpochMilli()
        else -> 2 to 0L
    }
}

private const val ROUND_REQUESTS = 4
