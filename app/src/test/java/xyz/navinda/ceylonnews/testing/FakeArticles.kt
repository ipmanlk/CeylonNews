package xyz.navinda.ceylonnews.testing

import java.util.concurrent.atomic.AtomicInteger
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleSpan
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/** Gives every address the same readable article, and counts the downloads it served. */
class FakePublisherArticles(var body: String = FakeStories.English.body) : ArticleRunner {
    private val downloads = AtomicInteger()

    /** How many article downloads have reached the publisher. */
    fun downloads(): Int = downloads.get()

    override suspend fun fetch(
        recipe: Recipe,
        sourceId: String,
        ref: ArticleRef,
        lane: Lane,
        budget: RunBudget
    ): RawArticle {
        downloads.incrementAndGet()
        return RawArticle(url = ref.url, title = ref.title, content = "<p>$body</p>")
    }

    override fun process(recipe: Recipe, raw: RawArticle): ArticleResult = ArticleResult.Success(
        title = raw.title.orEmpty(),
        text = body,
        source = ArticleAs.PAGE,
        blocks = listOf(ArticleContentBlock.Paragraph(listOf(ArticleSpan(body))))
    )

    override suspend fun processLimited(recipe: Recipe, raw: RawArticle): ArticleResult =
        process(recipe, raw)
}
