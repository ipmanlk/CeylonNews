package xyz.navinda.ceylonnews.testing

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleSpan
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListPageRequest
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence
import xyz.navinda.ceylonnews.ingest.timeline.EndReason

/** A publisher with three new stories and two older ones behind them. */
class FakePublisher(private val now: Instant) : ListRunner {
    override suspend fun latest(
        recipe: Recipe,
        sourceId: String,
        validators: Validators?,
        lane: Lane,
        listId: String?,
        budget: RunBudget,
        pipelineId: String?
    ): ListResult = page(listId, stories.take(NEWEST.size), end = null)

    override suspend fun history(
        recipe: Recipe,
        sourceId: String,
        cursor: Cursor?,
        lane: Lane,
        listId: String?,
        budget: RunBudget,
        pipelineId: String?
    ): ListResult = page(listId, stories, EndEvidence(EndReason.EMPTY_PAGE, now))

    override suspend fun page(request: ListPageRequest): ListResult =
        page(request.listId, stories, EndEvidence(EndReason.EMPTY_PAGE, now))

    private val stories: List<Item> = (NEWEST + OLDER).mapIndexed { index, title ->
        val url = "https://publisher.example/story-$index"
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

    companion object {
        val NEWEST = listOf("Rain reaches the hills", "New harbour opens", "School term begins")
        val OLDER = listOf("Tea prices rise", "Museum adds a wing")
    }
}

/** Gives every address the same readable article. */
class FakePublisherArticles : ArticleRunner {
    override suspend fun fetch(
        recipe: Recipe,
        sourceId: String,
        ref: ArticleRef,
        lane: Lane,
        budget: RunBudget
    ): RawArticle = RawArticle(url = ref.url, title = ref.title, content = "<p>$BODY</p>")

    override fun process(recipe: Recipe, raw: RawArticle): ArticleResult = ArticleResult.Success(
        title = raw.title.orEmpty(),
        text = BODY,
        source = ArticleAs.PAGE,
        blocks = listOf(ArticleContentBlock.Paragraph(listOf(ArticleSpan(BODY))))
    )

    override suspend fun processLimited(recipe: Recipe, raw: RawArticle): ArticleResult =
        process(recipe, raw)

    companion object {
        const val BODY = "The whole story in plain words, long enough to read as an article."
    }
}
