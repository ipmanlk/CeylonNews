package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import java.time.Duration
import java.time.Instant
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.store.StoredKeys
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.list.CardText
import xyz.navinda.ceylonnews.ingest.engine.list.StoredUrlKeys
import xyz.navinda.ceylonnews.ingest.engine.list.recipeListIds
import xyz.navinda.ceylonnews.ingest.recipe.Card
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeDefaults
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage

/**
 * Repairs what is already stored when a recipe part changes. The caller runs it inside the
 * bundle activation transaction, so the new recipes and their repairs commit together.
 * A card change only marks the stored cards dirty: cleaning happens afterwards in small
 * transactions, so a whole catalog changing at once cannot hold the activation for long.
 */
internal class RecipeActivation(
    private val database: NewsDatabase,
    private val clock: Clock,
    private val cardBudgetMillis: Long = CARD_BUDGET_MILLIS
) : RecipeChangeApplier {
    private val articles = database.articleDao()
    private val search = database.articleSearchDao()
    private val content = database.articleContentDao()
    private val coverage = database.coverageDao()
    private val coverageStore = CoverageStore(database)
    private val rejected = database.rejectedDao()
    private val catalog = database.catalogDao()
    private val pipelines = database.pipelineDao()
    private val recipeState = database.recipeStateDao()
    private val fillAttempts = database.fillAttemptDao()
    private val keyMover = StoredKeyMover(database)

    override suspend fun apply(change: RecipeChange) {
        val recipe = change.current.recipe
        database.withWriteTransaction {
            if (aliasesChanged(change)) moveHosts(change.pipelineId, recipe.site.hostAliases)
            if (change.cardChanged) articles.markCardsDirty(change.pipelineId)
            if (change.latestChanged) pipelines.clearValidators(change.pipelineId)
            if (change.latestChanged || change.historyChanged) {
                dropLists(change.pipelineId, recipe)
                shortenCoverage(change.pipelineId, recipe)
                rejected.deletePipeline(change.pipelineId)
                recipeState.setRecheckPages(change.pipelineId, RECHECK_PAGES)
                pipelines.scheduleNext(change.pipelineId, clock.nowMillis())
            }
            if (change.articleChanged) content.markForReprocessing(change.pipelineId)
            if (change.latestChanged || change.historyChanged || change.articleChanged) {
                fillAttempts.deletePipeline(change.pipelineId)
            }
        }
    }

    /**
     * Cleans stored raw cards again, up to [budgetMillis] of wall time. Rows left dirty stay
     * marked, so a later call or a restart finishes them without applying the whole recipe
     * again. Each batch checks [generation] inside its own transaction, so a recipe that
     * changed meanwhile stops the work instead of letting it write an old result.
     */
    suspend fun cleanCards(
        pipelineId: String,
        card: Card,
        generation: Long,
        budgetMillis: Long = cardBudgetMillis
    ): Int {
        if (budgetMillis <= 0) return 0
        val deadline = System.nanoTime() + budgetMillis * 1_000_000L
        var cleaned = 0
        while (System.nanoTime() < deadline) {
            val rows = articles.dirtyCards(pipelineId, CARD_BATCH)
            if (rows.isEmpty()) break
            val saved = database.withWriteTransaction {
                if (recipeState.generation(pipelineId) != generation) {
                    return@withWriteTransaction false
                }
                rows.forEach { row -> cleanCard(row, card) }
                true
            }
            if (!saved) break
            cleaned += rows.size
            if (rows.size < CARD_BATCH) break
        }
        return cleaned
    }

    /** Rows of one pipeline still waiting for card cleaning. */
    suspend fun pendingCards(pipelineId: String): Int = articles.countDirty(pipelineId)

    private suspend fun cleanCard(row: StoredArticleEntity, card: Card) {
        val title = CardText.title(row.titleRaw ?: row.title, card).ifBlank { row.title }
        val excerpt = CardText.excerpt(row.excerptRaw ?: row.excerpt, card)
        articles.saveCleanedCard(row.rowId, title, excerpt)
        search.updateCard(row.rowId, title, excerpt.orEmpty())
    }

    /**
     * A host alias change moves stored URL keys and story URLs. Two stories that now share
     * a key are merged, keeping the older row and moving its saved text, read place and
     * folder. Keys and URLs are written in batches, so a whole shelf moves in one transaction.
     */
    private suspend fun moveHosts(pipelineId: String, aliases: Map<String, String>?) {
        if (aliases.isNullOrEmpty()) return
        moveKeys(pipelineId, aliases)
        moveArticleUrls(pipelineId, aliases)
    }

    /**
     * Rewrites the stored URL keys of a pipeline and merges the rows that end up sharing
     * one. A publisher key names the pipeline it came from, so a host move leaves it alone.
     */
    private suspend fun moveKeys(pipelineId: String, aliases: Map<String, String>) {
        val rewrites = catalog.keysForPipeline(pipelineId).mapNotNull { entry ->
            if (StoredKeys.isPublisher(entry.key)) return@mapNotNull null
            StoredUrlKeys.rewrite(entry.key, aliases)?.let { rewritten ->
                if (rewritten == entry.key) null else entry.key to rewritten
            }
        }
        keyMover.move(rewrites)
    }

    /**
     * Rewrites stored story URLs with the same aliases as the keys. A saved story reads its
     * address through its article row, so opening a kept story reaches the new host. URLs
     * are grouped by the host they leave, so a whole shelf moves with a few statements.
     */
    private suspend fun moveArticleUrls(pipelineId: String, aliases: Map<String, String>) {
        val moves = articles.urlsForPipeline(pipelineId)
            .mapNotNull { StoredUrlKeys.urlMove(it.url, aliases) }
            .toSet()
        for (move in moves) {
            articles.rewriteUrlHead(
                pipelineId,
                move.old,
                move.new,
                "${move.old}/%",
                move.old.length + 1
            )
        }
    }

    /** Deletes the coverage of lists the changed recipe no longer reads. */
    private suspend fun dropLists(pipelineId: String, recipe: Recipe) {
        val wanted = recipeListIds(recipe)
        coverage.rowsForPipeline(pipelineId)
            .map { it.listId }
            .distinct()
            .filter { it !in wanted }
            .forEach { coverage.deleteList(pipelineId, it) }
    }

    /**
     * Shortens every covered list to [recheckFrom]. A stored place goes because the rules
     * that produced it changed, and the refresh is due now so the gap closes soon.
     */
    private suspend fun shortenCoverage(
        pipelineId: String,
        recipe: Recipe
    ) {
        val from = recheckFrom(pipelineId, recipe)
        val now = clock.nowMillis()
        for (list in coverageStore.load(pipelineId)) {
            val shortened = list.shortened(from)
            if (shortened != list) {
                coverageStore.saveList(pipelineId, list.listId, shortened.ranges, now)
            }
        }
    }

    /**
     * The instant before which coverage still stands. It normally reaches back the recipe's
     * `recheck_days`, but goes as far as the oldest rejected story when that is older, so a
     * story hidden for weeks by a wrong filter is found again. It never passes 30 days.
     */
    private suspend fun recheckFrom(
        pipelineId: String,
        recipe: Recipe
    ): Instant {
        val days = (
            (recipe.history as? History.Pages)?.recheckDays
                ?: RecipeDefaults.HISTORY_RECHECK_DAYS
            ).coerceIn(0, MAX_RECHECK_DAYS)
        val now = Instant.ofEpochMilli(clock.nowMillis())
        val window = now.minus(Duration.ofDays(days.toLong()))
        val oldestRejected = rejected.oldestSortAt(pipelineId)?.let(Instant::ofEpochMilli)
        val candidate = oldestRejected?.let { minOf(it, window) } ?: window
        return maxOf(now.minus(Duration.ofDays(MAX_RECHECK_DAYS.toLong())), candidate)
    }

    private fun aliasesChanged(change: RecipeChange): Boolean {
        val previous = change.previousRecipe
        val aliases = change.current.recipe.site.hostAliases.orEmpty()
        return if (previous != null) {
            previous.site.hostAliases.orEmpty() != aliases
        } else {
            // The old recipe is gone (an app update replaced its bundle), so any part that
            // carries the site may have changed. Rewriting a key that already points at the
            // current host does nothing.
            change.latestChanged || change.historyChanged || change.articleChanged
        }
    }

    private companion object {
        const val CARD_BATCH = 200
        const val CARD_BUDGET_MILLIS = 1_000L
        const val RECHECK_PAGES = 3
        const val MAX_RECHECK_DAYS = 30
    }
}
