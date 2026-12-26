package xyz.navinda.ceylonnews.data.store

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.article.ArticleMaintenance
import xyz.navinda.ceylonnews.data.cache.HttpCache
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock

/** What a reset removed, and the generation that now fences every earlier worker. */
data class ResetReport(
    val generationRaisedTo: Long = 0,
    val generationFloor: Long = 0,
    val storiesDeleted: Int = 0,
    val rawFilesDeleted: Int = 0,
    val savedImagesCleared: Boolean = false,
    val settingsReset: Boolean = false,
    val catalogReset: Boolean = false,
    val bytesBefore: Long = 0,
    val bytesAfter: Long = 0,
    val vacuumed: Boolean = false
)

/**
 * The Settings reset. Every step is small and repeatable: raising the generation comes
 * first, so work that began earlier cannot write; then the tables are cleared in one
 * transaction, the raw directory is emptied, the image and HTTP caches are cleared,
 * settings return to the language choice, the stored bundle is dropped in favour of the
 * packaged one, and the generation floor is set above the raised value.
 *
 * Saved stories are part of "everything", so their rows, bodies, raw copies and images
 * go with the rest. A kill between steps leaves a partly cleared store that the same
 * reset can finish; the raw directory is emptied as a whole because once its rows are
 * gone no other sweep could name the files, including ones younger than the orphan grace.
 */
class StoreReset(
    private val database: NewsDatabase,
    private val maintenance: ArticleMaintenance? = null,
    private val savedImages: SavedImageStore? = null,
    private val httpCache: HttpCache? = null,
    private val imageCache: ImageCache? = null,
    private val generation: GenerationControl = GenerationControl.None,
    private val settings: SettingsReset = SettingsReset.None,
    private val catalog: CatalogReset = CatalogReset.None,
    private val hooks: ResetHooks = ResetHooks.None,
    private val storage: StorageSpace = StorageSpace { Long.MAX_VALUE },
    private val clock: Clock = Clock { System.currentTimeMillis() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    vacuumCooldownMillis: Long = DEFAULT_VACUUM_COOLDOWN_MILLIS
) {
    private val space = StoreSpace(database, storage, clock, vacuumCooldownMillis)

    suspend fun run(): ResetReport {
        val raised = generation.raise()
        return withContext(dispatcher) {
            // Stop the jobs first: a worker that already holds the store finishes quickly
            // once cancelled, and no new shared work starts behind the reset.
            hooks.cancelBackgroundWork()
            StoreWork.exclusive {
                val before = space.stats().bytes
                hooks.clearBrowserStorage()
                val stories = database.articleDao().count()
                database.clearAllTables()
                val raw = maintenance?.clearRawDirectory()
                savedImages?.clearAll()
                imageCache?.clear()
                httpCache?.clear()
                settings.reset()
                catalog.reset()
                val floor = generation.set(raised + 1)
                hooks.refreshWidget()
                hooks.restartBackgroundWork()
                val vacuumed = space.reclaim()
                val after = space.stats().bytes
                ResetReport(
                    generationRaisedTo = raised,
                    generationFloor = floor,
                    storiesDeleted = stories,
                    rawFilesDeleted = raw?.filesDeleted ?: 0,
                    savedImagesCleared = savedImages != null,
                    settingsReset = settings !== SettingsReset.None,
                    catalogReset = catalog !== CatalogReset.None,
                    bytesBefore = before,
                    bytesAfter = after,
                    vacuumed = vacuumed
                )
            }
        }
    }

    /** Reset source list: drop stored bundles and return to the packaged catalog only. */
    suspend fun resetSources() {
        StoreWork.exclusive { catalog.reset() }
    }

    private companion object {
        const val DEFAULT_VACUUM_COOLDOWN_MILLIS = 24L * 60 * 60 * 1000
    }
}
