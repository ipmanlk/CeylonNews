package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import kotlinx.coroutines.CancellationException
import xyz.navinda.ceylonnews.data.log.CnLogger
import xyz.navinda.ceylonnews.data.store.CatalogStateEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.RecipeStateEntity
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
    /** Moves stories for renames, drops removed sources and saves the recipe state. */
    suspend fun apply(plan: CatalogPlan, row: CatalogStateEntity) {
        val carriedHealth = mutableMapOf<String, PipelineEntity>()
        for (rename in plan.renames) {
            val target = plan.pipelines.firstOrNull { it.id == rename.to } ?: continue
            val old = database.pipelineDao().byId(rename.from)
            if (old != null) {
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
}
