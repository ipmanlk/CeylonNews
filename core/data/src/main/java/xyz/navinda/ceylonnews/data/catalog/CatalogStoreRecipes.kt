package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.recipe.Card

/** One pipeline whose dirty cards still need the card part of its current recipe. */
private data class CardCleaning(val pipelineId: String, val card: Card, val generation: Long)

/**
 * Records that the recipe now in use fetched and parsed a pipeline successfully, so
 * it becomes the fallback for the next unsupported bundle.
 */
suspend fun CatalogStore.markRecipeWorked(pipelineId: String): Boolean =
    withContext(storeDispatcher) {
        storeMutex.withLock {
            val current = currentStateLocked()
            val row = storeDatabase.recipeStateDao().byPipeline(pipelineId)
                ?: return@withLock false
            val active = row.activeBundle ?: return@withLock false
            storeDatabase.withWriteTransaction {
                storeDatabase.recipeStateDao().save(
                    row.copy(goodBundle = active, recipeFailures = 0)
                )
            }
            storePublished.value = current.copy(
                pipelines = current.pipelines.map { pipeline ->
                    if (pipeline.id == pipelineId) {
                        pipeline.copy(goodVersion = active)
                    } else {
                        pipeline
                    }
                }
            )
            true
        }
    }

/**
 * Records a failed fetch of the recipe now in use. Only a failure that points at the
 * recipe counts; offline, a server error and a bot check never do. The third such
 * failure without a success undoes the recipe, and the decision survives a restart
 * because it comes from the stored failure count. From that failure on, the store also
 * asks for an update check, because a newer bundle may already carry the repair.
 */
suspend fun CatalogStore.recordRecipeFailure(pipelineId: String, kind: FailureKind): Boolean =
    withContext(storeDispatcher) {
        storeMutex.withLock {
            if (!kind.isRecipeProblem) return@withLock false
            val current = currentStateLocked()
            val pipeline = current.pipeline(pipelineId) ?: return@withLock false
            if (!pipeline.fetches) return@withLock false
            val row = storeDatabase.recipeStateDao().byPipeline(pipelineId)
                ?: return@withLock false
            val active = row.activeBundle ?: pipeline.supplyVersion
                ?: return@withLock false
            storeDatabase.withWriteTransaction {
                storeDatabase.recipeStateDao().recordFailure(pipelineId, active)
            }
            if (row.recipeFailures + 1 >= UNDO_FAILURES) {
                storePublished.value = null
                currentStateLocked()
                onRecipeFailing()
            }
            true
        }
    }

/** The generation of the recipe a pipeline runs now, for work that must not save later. */
suspend fun CatalogStore.generation(pipelineId: String): Long = withContext(storeDispatcher) {
    storeMutex.withLock {
        currentStateLocked().pipeline(pipelineId)?.generation
            ?: storeDatabase.recipeStateDao().generation(pipelineId)
            ?: 0
    }
}

/** Whether work that captured [generation] still runs the current recipe. */
suspend fun CatalogStore.isCurrent(pipelineId: String, generation: Long): Boolean =
    withContext(storeDispatcher) {
        storeMutex.withLock {
            val pipeline = currentStateLocked().pipeline(pipelineId)
                ?: return@withLock false
            pipeline.fetches && pipeline.generation == generation
        }
    }

/**
 * Runs [save] in one write transaction only while the pipeline still runs [generation].
 * Checking and writing commit together, so a recipe change cannot land between them.
 * [isCurrent] alone does not close that gap; work that saves checks here instead.
 */
suspend fun <T> CatalogStore.saveIfCurrent(
    pipelineId: String,
    generation: Long,
    save: suspend () -> T
): T? = withContext(storeDispatcher) {
    storeDatabase.withWriteTransaction {
        if (storeDatabase.recipeStateDao().generation(pipelineId) != generation) {
            null
        } else {
            save()
        }
    }
}

/** Older history pages the next refresh still owes a recipe change. */
suspend fun CatalogStore.recheckPages(pipelineId: String): Int = withContext(storeDispatcher) {
    storeDatabase.recipeStateDao().recheckPages(pipelineId) ?: 0
}

/**
 * Cleans another batch of stored cards left dirty by a recipe change. One short budget
 * covers every pipeline together, and the store lock is not held while the rows are
 * cleaned, so a start that changed the whole catalog stays quick. Each batch checks the
 * pipeline's generation, so work from a recipe that changed meanwhile is dropped.
 */
suspend fun CatalogStore.cleanPendingCards(): Int = withContext(storeDispatcher) {
    val targets = storeMutex.withLock {
        val current = currentStateLocked()
        storeDatabase.articleDao().dirtyPipelines().mapNotNull { id ->
            val pipeline = current.pipeline(id) ?: return@mapNotNull null
            val card = pipeline.recipe?.card ?: return@mapNotNull null
            CardCleaning(id, card, pipeline.generation)
        }
    }
    if (targets.isEmpty()) return@withContext 0
    val deadline = System.nanoTime() + storeCardBudget * 1_000_000L
    var cleaned = 0
    for (target in targets) {
        val remaining = (deadline - System.nanoTime()) / 1_000_000L
        if (remaining <= 0) break
        cleaned += storeCards.cleanCards(
            target.pipelineId,
            target.card,
            target.generation,
            remaining
        )
    }
    cleaned
}

/** Stored cards of one pipeline still waiting for cleaning. */
suspend fun CatalogStore.pendingCards(pipelineId: String): Int = withContext(storeDispatcher) {
    storeMutex.withLock { storeCards.pendingCards(pipelineId) }
}
