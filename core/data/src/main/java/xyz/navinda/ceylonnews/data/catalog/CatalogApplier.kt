package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import kotlinx.coroutines.CancellationException
import xyz.navinda.ceylonnews.data.log.CnLogger
import xyz.navinda.ceylonnews.data.store.CatalogStateEntity
import xyz.navinda.ceylonnews.data.store.FillAttemptEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.RecipeStateEntity
import xyz.navinda.ceylonnews.data.store.StoredKeys
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * Writes one activation. The caller keeps every call inside its write transaction, so a
 * rename moves stories, coverage and health together with the recipe rows, and a kill
 * leaves either the old or the new catalog.
 */
internal class CatalogApplier(
    private val database: NewsDatabase,
    private val selection: SourceSelectionMover,
    private val recipeChanges: RecipeChangeApplier,
    private val clock: Clock,
    private val logger: CnLogger
) {
    private val keyMover = StoredKeyMover(database)

    /** Moves stories for renames, drops removed sources and saves the recipe state. */
    suspend fun apply(plan: CatalogPlan, row: CatalogStateEntity) {
        val carriedHealth = mutableMapOf<String, PipelineEntity>()
        for (rename in plan.renames) {
            val target = plan.pipelines.firstOrNull { it.id == rename.to } ?: continue
            val old = database.pipelineDao().byId(rename.from)
            if (old != null) {
                movePublisherKeys(rename.from, rename.to)
                moveRejections(rename.from, rename.to)
                moveAttempts(rename.from, rename.to)
                database.catalogDao().moveArticles(
                    from = rename.from,
                    to = rename.to,
                    sourceId = target.sourceId,
                    sourceName = target.sourceName,
                    language = target.language
                )
                database.catalogDao().moveCoverage(rename.from, rename.to)
                database.pipelineDao().delete(rename.from)
                if (database.pipelineDao().byId(rename.to) == null) {
                    carriedHealth[rename.to] = old
                }
            }
            database.recipeStateDao().delete(rename.from)
        }
        for (id in plan.removals) {
            database.pipelineDao().delete(id)
            database.recipeStateDao().delete(id)
            database.catalogDao().deleteCoverage(id)
            database.catalogDao().deleteRejected(id)
            database.fillAttemptDao().deletePipeline(id)
        }
        for (planned in plan.pipelines) {
            val existing = carriedHealth[planned.id] ?: database.pipelineDao().byId(planned.id)
            val applied = planned.appliedHashes
            val entity = (existing ?: PipelineEntity(id = planned.id)).copy(
                id = planned.id,
                sourceId = planned.sourceId,
                language = planned.language,
                latestHash = applied?.latest ?: existing?.latestHash,
                historyHash = applied?.history ?: existing?.historyHash,
                articleHash = applied?.article ?: existing?.articleHash,
                cardHash = applied?.card ?: existing?.cardHash
            )
            database.pipelineDao().save(entity)
            database.recipeStateDao().save(
                RecipeStateEntity(
                    pipelineId = planned.id,
                    activeBundle = planned.supplyVersion,
                    goodBundle = planned.goodVersion,
                    recipeFailures = planned.failures,
                    undoneIn = planned.undoneIn,
                    generation = planned.generation,
                    recheckPages = planned.recheckPages
                )
            )
        }
        plan.changes.forEach { recipeChanges.apply(it) }
        val now = clock.nowMillis()
        database.catalogStateDao().save(
            row.copy(
                highestSeen = plan.highestSeen,
                downloaded = plan.downloadedVersion,
                updatedAt = if ((row.highestSeen ?: 0) < plan.baseVersion) {
                    now
                } else {
                    row.updatedAt
                }
            )
        )
    }

    /**
     * A renamed pipeline's stored publisher keys take the new pipeline, because that id is
     * part of the key. Rows that end up sharing a key are merged like a host move.
     */
    private suspend fun movePublisherKeys(from: String, to: String) {
        val fromPrefix = StoredKeys.publisherPrefix(from)
        val toPrefix = StoredKeys.publisherPrefix(to)
        val rewrites = database.catalogDao().keysForPipeline(from).mapNotNull { entry ->
            if (!entry.key.startsWith(fromPrefix)) return@mapNotNull null
            entry.key to toPrefix + entry.key.removePrefix(fromPrefix)
        }
        keyMover.move(rewrites)
    }

    /**
     * A renamed pipeline's rejected publisher ids take the new prefix, so they still hide
     * the stories that pipeline turned away. A rejection that already names the same story
     * under the new id gives way to the moved one.
     */
    private suspend fun moveRejections(from: String, to: String) {
        val fromPrefix = StoredKeys.publisherPrefix(from)
        val toPrefix = StoredKeys.publisherPrefix(to)
        val rows = database.rejectedDao().rowsFor(from)
            .filter { it.key.startsWith(fromPrefix) }
        if (rows.isEmpty()) {
            database.catalogDao().moveRejectedPipeline(from, to)
            return
        }
        val moved = rows.map { row ->
            row.copy(key = toPrefix + row.key.removePrefix(fromPrefix), pipelineId = to)
        }
        for (chunk in (rows.map { it.key } + moved.map { it.key }).chunked(KEY_BATCH)) {
            database.rejectedDao().deleteKeys(chunk)
        }
        database.rejectedDao().saveAll(moved)
        database.catalogDao().moveRejectedPipeline(from, to)
    }

    /**
     * A renamed pipeline carries its page-fill attempts, with publisher keys taking the
     * new pipeline prefix as stored keys do. An attempt already held under the new
     * pipeline keeps the larger count and the later time.
     */
    private suspend fun moveAttempts(from: String, to: String) {
        if (from == to) return
        val attempts = database.fillAttemptDao()
        val rows = attempts.rowsForPipeline(from)
        if (rows.isEmpty()) return
        val existing = attempts.rowsForPipeline(to).associateBy { it.key }
        attempts.deletePipeline(from)
        val fromPrefix = StoredKeys.publisherPrefix(from)
        val toPrefix = StoredKeys.publisherPrefix(to)
        val merged = linkedMapOf<String, FillAttemptEntity>()
        existing.values.forEach { merged[it.key] = it }
        rows.forEach { row ->
            val key = if (row.key.startsWith(fromPrefix)) {
                toPrefix + row.key.removePrefix(fromPrefix)
            } else {
                row.key
            }
            val prior = merged[key]
            merged[key] = FillAttemptEntity(
                pipelineId = to,
                key = key,
                attempts = maxOf(prior?.attempts ?: 0, row.attempts),
                lastAttemptAt = laterOf(prior?.lastAttemptAt, row.lastAttemptAt)
            )
        }
        attempts.saveAll(merged.values.toList())
    }

    private fun laterOf(first: Long?, second: Long?): Long? = when {
        first == null -> second
        second == null -> first
        else -> maxOf(first, second)
    }

    /** Records the bundle version whose files are on disk, before any activation. */
    suspend fun recordDownloaded(version: Int) {
        database.withWriteTransaction {
            val row = database.catalogStateDao().read() ?: CatalogStateEntity()
            database.catalogStateDao().save(row.copy(downloaded = version))
        }
    }

    /** Puts the downloaded row back after an activation failed, so no start retries it. */
    suspend fun restoreDownloaded(version: Int?) {
        try {
            database.withWriteTransaction {
                val row = database.catalogStateDao().read() ?: CatalogStateEntity()
                database.catalogStateDao().save(row.copy(downloaded = version))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logger.warn("the downloaded bundle version could not be restored", error)
        }
    }

    /** Follows the renames and removals in the user's source selection. */
    suspend fun moveSelection(plan: CatalogPlan) {
        for (rename in plan.renames) {
            attempt("the selection for ${rename.from} could not be renamed") {
                selection.renamed(rename.from, rename.to)
            }
        }
        for (id in plan.removals) {
            attempt("the selection for $id could not be removed") {
                selection.removed(id)
            }
        }
    }

    private suspend fun attempt(message: String, action: suspend () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            logger.warn(message, error)
        }
    }

    private companion object {
        const val KEY_BATCH = 500
    }
}
