package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.article.ArticleMaintenance
import xyz.navinda.ceylonnews.data.cache.HttpCache
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock

/** What clear cache removed, and how much the database shrank at once. */
data class CacheClearReport(
    val generationRaisedTo: Long = 0,
    val textDeleted: Int = 0,
    val searchRowsCleared: Int = 0,
    val rawRowsDeleted: Int = 0,
    val rawFilesDeleted: Int = 0,
    val validatorsCleared: Int = 0,
    val etagsCleared: Int = 0,
    val savedStoriesKept: Int = 0,
    val bytesBefore: Long = 0,
    val bytesAfter: Long = 0,
    val vacuumed: Boolean = false
)

/**
 * The Settings clear-cache action for the stored feed. It raises the generation first,
 * then drops cached article text, raw copies, search text, the HTTP and image caches,
 * and the publisher validators and bundle ETags that would otherwise answer "not
 * modified" for lists whose coverage is unchanged.
 *
 * Saved stories keep their text, raw copy and image. Stories, read history, saved rows
 * and coverage stay, so a cleared device still has a full feed and an accurate horizon.
 * Page and ties cursors are left alone because nothing about the lists changed.
 */
class StoreCacheClear(
    private val database: NewsDatabase,
    private val maintenance: ArticleMaintenance? = null,
    private val savedImages: SavedImageStore? = null,
    private val httpCache: HttpCache? = null,
    private val imageCache: ImageCache? = null,
    private val generation: GenerationControl = GenerationControl.None,
    private val storage: StorageSpace = StorageSpace { Long.MAX_VALUE },
    private val clock: Clock = Clock { System.currentTimeMillis() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    vacuumCooldownMillis: Long = DEFAULT_VACUUM_COOLDOWN_MILLIS
) {
    private val space = StoreSpace(database, storage, clock, vacuumCooldownMillis)

    suspend fun run(): CacheClearReport {
        val raised = generation.raise()
        return withContext(dispatcher) {
            StoreWork.exclusive {
                val before = space.stats().bytes
                val content = database.articleContentDao()
                val search = database.articleSearchDao()
                val savedIds = database.savedArticleDao().savedIds()
                var text = 0
                var searchRows = 0
                var rawRows = 0
                var rawFiles = 0
                database.withWriteTransaction {
                    text += content.deleteUnsavedBodies()
                    searchRows += search.clearUnsavedSearchText()
                }
                maintenance?.clearUnsavedRaw()?.let {
                    rawRows += it.rowsDeleted
                    rawFiles += it.filesDeleted
                }
                val etags = database.catalogStateDao().clearEtags()
                var validators = 0
                for (pipeline in database.pipelineDao().all()) {
                    validators += database.pipelineDao().clearValidators(pipeline.id)
                }
                savedImages?.pruneOrphans(savedIds.toSet())
                imageCache?.clear()
                httpCache?.clear()
                val changed = text > 0 || searchRows > 0 || rawRows > 0
                val vacuumed = if (changed) space.reclaim() else false
                val after = space.stats().bytes
                CacheClearReport(
                    generationRaisedTo = raised,
                    textDeleted = text,
                    searchRowsCleared = searchRows,
                    rawRowsDeleted = rawRows,
                    rawFilesDeleted = rawFiles,
                    validatorsCleared = validators,
                    etagsCleared = etags,
                    savedStoriesKept = savedIds.size,
                    bytesBefore = before,
                    bytesAfter = after,
                    vacuumed = vacuumed
                )
            }
        }
    }

    private companion object {
        const val DEFAULT_VACUUM_COOLDOWN_MILLIS = 24L * 60 * 60 * 1000
    }
}
