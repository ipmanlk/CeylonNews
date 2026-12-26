package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.DatePeriod
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.TimedStory

/** How one list's coverage is written beside the stories of an answer. */
internal sealed interface CoverageWrite {
    val listId: String

    /** A newest answer, or page one when joining a list. */
    data class Latest(
        override val listId: String,
        val startedAt: Instant,
        val page: List<TimedStory>,
        val end: EndEvidence? = null,
        val slack: java.time.Duration = java.time.Duration.ZERO
    ) : CoverageWrite

    /** A dated answer, which claims the calendar period its page belongs to. */
    data class Period(override val listId: String, val period: DatePeriod, val startedAt: Instant) :
        CoverageWrite

    /** A `304`, which moves the list's top to the request start without touching its range. */
    data class NotModified(override val listId: String, val startedAt: Instant) : CoverageWrite

    /** An older-page walk that already worked out the full coverage to save. */
    data class Replace(override val listId: String, val coverage: ListCoverage) : CoverageWrite {
        init {
            require(coverage.listId == listId) { "Coverage must belong to the saved list" }
        }
    }
}

/** Everything one saving transaction writes. */
internal data class ListSavePlan(
    val info: PipelineStoryInfo,
    val pages: List<PageItems>,
    val origin: StoryOrigin,
    val now: Instant,
    val recipe: Recipe? = null,
    val coverage: List<CoverageWrite> = emptyList(),
    /** The coverage each list held when the caller read it, so a newer write is kept. */
    val from: Map<String, ListCoverage>? = null,
    val announceBefore: Long? = null,
    val announceCutoff: Instant? = null,
    /** A recheck's remaining page count, written in this same transaction. */
    val recheckPages: Int? = null,
    /** Inline text already processed before the transaction, waiting for its row. */
    val preparedBodies: List<PreparedBody> = emptyList()
)

/** What a saving transaction wrote, and which lists a newer writer had already changed. */
internal data class ListSaveOutcome(
    val stats: StorySaveStats = StorySaveStats(),
    val changed: Set<String> = emptySet(),
    /** Covered lists whose `304` arrived without a range, so their validators must go. */
    val forgetValidators: Set<String> = emptySet()
)

/**
 * The one saving path shared by a refresh and by scrolling. It writes stories, keys,
 * search rows, inline text and the coverage the answer proves in the caller's
 * transaction, so a refresh and a walk can never disagree about what was covered.
 */
internal class ListSaver(
    private val database: NewsDatabase,
    nowMillis: () -> Long,
    rawCopies: RawCopyStore? = null
) {
    private val coverage = CoverageStore(database)
    private val stories = StorySaver(database, nowMillis)
    private val inlineBodies = InlineBodyWriter(database, rawCopies)

    /** Writes [plan] end to end when no caller manages prepared raw files. */
    suspend fun save(plan: ListSavePlan): ListSaveOutcome {
        val prepared = prepare(plan)
        return try {
            val outcome = save(plan, prepared)
            prepared.commitCleanup()
            outcome
        } catch (error: Exception) {
            prepared.discardAll()
            throw error
        }
    }

    /** Prepares raw files for [plan] before its transaction starts. */
    fun prepare(plan: ListSavePlan): PreparedListSave =
        inlineBodies.prepare(plan.pages.flatMap { it.items }, plan.preparedBodies, plan.now)

    /** Writes [plan] with prepared raw files; call inside the transaction. */
    suspend fun save(plan: ListSavePlan, prepared: PreparedListSave): ListSaveOutcome {
        var changed = emptySet<String>()
        var forget = emptySet<String>()
        val outcome = stories.save(
            info = plan.info,
            pages = plan.pages,
            origin = plan.origin,
            now = plan.now,
            recipe = plan.recipe,
            announceBefore = plan.announceBefore,
            announceCutoff = plan.announceCutoff
        )
        var stats = outcome.stats
        if (outcome.savedRows.isNotEmpty()) {
            stats += inlineBodies.savePrepared(
                info = plan.info,
                prepared = plan.preparedBodies,
                inlineRows = outcome.inlineRows,
                savedRows = outcome.savedRows,
                files = prepared,
                now = plan.now
            )
        }
        for (write in plan.coverage) {
            val current = coverage.loadList(plan.info.pipelineId, write.listId)
            when (write) {
                is CoverageWrite.Latest -> {
                    val updated = current.recordLatest(
                        startedAt = write.startedAt,
                        page = write.page,
                        slack = write.slack,
                        explicitEnd = write.end
                    )
                    coverage.saveList(
                        plan.info.pipelineId,
                        write.listId,
                        updated.ranges,
                        plan.now.toEpochMilli()
                    )
                }

                is CoverageWrite.Period -> {
                    val updated = current.recordPeriod(write.period, write.startedAt)
                    coverage.saveList(
                        plan.info.pipelineId,
                        write.listId,
                        updated.ranges,
                        plan.now.toEpochMilli()
                    )
                }

                is CoverageWrite.NotModified -> {
                    val updated = current.recordNotModified(write.startedAt)
                    if (updated.forgetValidators) {
                        forget += write.listId
                    } else {
                        coverage.saveList(
                            plan.info.pipelineId,
                            write.listId,
                            updated.coverage.ranges,
                            plan.now.toEpochMilli()
                        )
                    }
                }

                is CoverageWrite.Replace -> {
                    val expected = plan.from?.get(write.listId)
                    if (expected != null && current != expected) {
                        changed += write.listId
                        continue
                    }
                    coverage.saveList(
                        plan.info.pipelineId,
                        write.listId,
                        write.coverage.ranges,
                        plan.now.toEpochMilli()
                    )
                }
            }
        }
        if (plan.recheckPages != null) {
            database.recipeStateDao().setRecheckPages(
                plan.info.pipelineId,
                plan.recheckPages.coerceAtLeast(0)
            )
        }
        return ListSaveOutcome(stats, changed, forget)
    }
}

/** A list answer as coverage reads it, from its raw list times. */
internal fun coveragePage(
    items: List<xyz.navinda.ceylonnews.ingest.engine.Item>
): List<TimedStory> =
    items.map { item ->
        TimedStory(
            at = item.time?.at,
            precision = item.time?.precision ?: TimePrecision.EXACT,
            keys = item.keys
        )
    }

/** The coverage of a list as an empty value when no rows are stored yet. */
internal fun ListCoverage?.orEmpty(listId: String): ListCoverage =
    this ?: ListCoverage(listId, emptyList())

/** The ranges of a list answer, ready for a `Replace` write. */
internal fun ListCoverage.rangesOrEmpty(): List<CoverageRange> = ranges
