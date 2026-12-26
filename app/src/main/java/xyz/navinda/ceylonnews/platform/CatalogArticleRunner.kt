package xyz.navinda.ceylonnews.platform

import java.time.Clock
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.CatalogWordTables
import xyz.navinda.ceylonnews.data.catalog.activeWordTables
import xyz.navinda.ceylonnews.data.catalog.wordTables
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.RecipeArticleRunner
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/**
 * Runs article recipes with the language tables from the catalog bundle in use.
 * The recipe runner is rebuilt only when the bundle tables change identity.
 */
internal class CatalogArticleRunner(
    private val fetcher: HttpFetcher,
    private val catalog: CatalogStore,
    private val clock: Clock,
    private val renderer: PageRenderer
) : ArticleRunner {
    private val lock = Any()
    private var cachedTables: CatalogWordTables? = null
    private var cachedRunner: RecipeArticleRunner? = null

    private fun runnerFor(tables: CatalogWordTables): RecipeArticleRunner? {
        val english = tables.english ?: return null
        if (tables.tables.isEmpty()) return null
        synchronized(lock) {
            val existing = cachedRunner
            if (existing != null && cachedTables === tables) return existing
            val runner = RecipeArticleRunner(
                fetcher = fetcher,
                tables = tables.tables,
                english = english,
                renderer = renderer,
                clock = clock
            )
            cachedTables = tables
            cachedRunner = runner
            return runner
        }
    }

    override suspend fun fetch(
        recipe: Recipe,
        sourceId: String,
        ref: ArticleRef,
        lane: Lane,
        budget: RunBudget
    ): RawArticle {
        val runner = runnerFor(catalog.wordTables())
            ?: return RawArticle(
                url = ref.url,
                failure = FailureKind.WRONG_TYPE,
                detail = "missing_words"
            )
        return runner.fetch(recipe, sourceId, ref, lane, budget)
    }

    override fun process(recipe: Recipe, raw: RawArticle): ArticleResult {
        val runner = runnerFor(catalog.activeWordTables())
            ?: return ArticleResult.Failed(
                FailureKind.WRONG_TYPE,
                detail = "missing_words",
                tried = raw.tried
            )
        return runner.process(recipe, raw)
    }

    override suspend fun processLimited(recipe: Recipe, raw: RawArticle): ArticleResult {
        val runner = runnerFor(catalog.wordTables())
            ?: return ArticleResult.Failed(
                FailureKind.WRONG_TYPE,
                detail = "missing_words",
                tried = raw.tried
            )
        return runner.processLimited(recipe, raw)
    }
}
