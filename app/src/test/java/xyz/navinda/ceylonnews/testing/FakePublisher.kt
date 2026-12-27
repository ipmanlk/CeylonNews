package xyz.navinda.ceylonnews.testing

import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListPageRequest
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence
import xyz.navinda.ceylonnews.ingest.timeline.EndReason

/** The publisher calls a test can count or park. */
enum class PublisherCall { LATEST, HISTORY, PAGE }

/**
 * One parked call. [arrived] completes once the call is inside the publisher; the call
 * resumes only after [release] completes. Tests use this instead of sleeping.
 */
class PublisherHold {
    val arrived = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
}

/** A publisher with three newest stories and two older ones behind them. */
class FakePublisher(var now: Instant, var stories: FakeStories = FakeStories.English) :
    ListRunner {
    private val counts = PublisherCall.entries.associateWith { AtomicInteger() }
    private val holds = ConcurrentHashMap<PublisherCall, PublisherHold>()

    /** Parks the next [call] until the returned hold is released. */
    fun holdNext(call: PublisherCall): PublisherHold =
        PublisherHold().also { holds[call] = it }

    /** How many [call]s have reached the publisher, parked or not. */
    fun calls(call: PublisherCall): Int = counts.getValue(call).get()

    fun totalCalls(): Int = counts.values.sumOf { it.get() }

    override suspend fun latest(
        recipe: Recipe,
        sourceId: String,
        validators: Validators?,
        lane: Lane,
        listId: String?,
        budget: RunBudget,
        pipelineId: String?
    ): ListResult {
        enter(PublisherCall.LATEST)
        return page(listId, items().take(stories.newest.size), end = null)
    }

    override suspend fun history(
        recipe: Recipe,
        sourceId: String,
        cursor: Cursor?,
        lane: Lane,
        listId: String?,
        budget: RunBudget,
        pipelineId: String?
    ): ListResult {
        enter(PublisherCall.HISTORY)
        return page(listId, items(), EndEvidence(EndReason.EMPTY_PAGE, now))
    }

    override suspend fun page(request: ListPageRequest): ListResult {
        enter(PublisherCall.PAGE)
        return page(request.listId, items(), end = null)
    }

    private suspend fun enter(call: PublisherCall) {
        counts.getValue(call).incrementAndGet()
        val hold = holds.remove(call) ?: return
        hold.arrived.complete(Unit)
        hold.release.await()
    }

    private fun items(): List<Item> = (stories.newest + stories.older).mapIndexed { index, title ->
        // The address follows the headline, so a story keeps its address when newer ones arrive.
        val url = "https://publisher.example/story-${title.hashCode().toUInt().toString(16)}"
        val at = now.minusSeconds(3_600L * (index + 1))
        Item(
            keys = listOf(ArticleKey(url)),
            url = url,
            titleRaw = title,
            title = title,
            excerpt = "Summary of $title",
            filled = true,
            time = ParsedTime(at, TimePrecision.EXACT, TimeSource.LIST, confidence = 90)
        )
    }

    private fun page(listId: String?, items: List<Item>, end: EndEvidence?) = ListResult.Page(
        items = items,
        next = null,
        end = end,
        validators = null,
        answerNow = now,
        listId = listId ?: ListPageRequest.DEFAULT_LIST_ID,
        answerItems = items.size
    )
}
