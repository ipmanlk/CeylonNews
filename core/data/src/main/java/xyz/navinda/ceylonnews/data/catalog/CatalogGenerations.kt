package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.store.GenerationControl

/**
 * Raises every pipeline's generation and republishes the catalog, so new work captures the
 * raised value and old work can no longer save. The row change and the republished state are
 * separate writes; a kill between them leaves the database ahead, which only drops work.
 */
suspend fun CatalogStore.raiseGenerations(): Long = withContext(storeDispatcher) {
    storeMutex.withLock {
        storeDatabase.withWriteTransaction {
            storeDatabase.recipeStateDao().raiseAllGenerations()
        }
        storePublished.value = null
        currentStateLocked().pipelines.maxOfOrNull { it.generation } ?: 0
    }
}

/**
 * Sets one generation floor for every pipeline, above every value a running worker could
 * have captured. A reset rebuilds the recipe rows from the packaged bundle, so this runs
 * after that rebuild.
 */
suspend fun CatalogStore.setGenerationFloor(floor: Long): Long = withContext(storeDispatcher) {
    storeMutex.withLock {
        storeDatabase.withWriteTransaction {
            storeDatabase.recipeStateDao().setAllGenerations(floor)
        }
        storePublished.value = null
        val state = currentStateLocked()
        maxOf(floor, state.pipelines.maxOfOrNull { it.generation } ?: floor)
    }
}

/** The catalog behind the store's small generation seam. */
class CatalogGenerationControl(private val catalog: CatalogStore) : GenerationControl {
    override suspend fun raise(): Long = catalog.raiseGenerations()

    override suspend fun set(value: Long): Long = catalog.setGenerationFloor(value)
}
