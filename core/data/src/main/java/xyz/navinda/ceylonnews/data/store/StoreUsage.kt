package xyz.navinda.ceylonnews.data.store

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.SavedImageStore

/** What the app keeps on the phone, split into what clearing the cache can free. */
data class CacheUsage(
    val articleBytes: Long,
    val imageBytes: Long,
    val savedImageBytes: Long
) {
    val totalBytes: Long
        get() = articleBytes + imageBytes + savedImageBytes

    /** The bytes the clear action can actually reclaim. */
    val reclaimableBytes: Long
        get() = articleBytes + imageBytes
}

/** Measures the storage row in Settings. Saved stories are not counted as cache. */
class StoreUsage(
    private val database: NewsDatabase,
    private val imageCache: ImageCache,
    private val savedImages: SavedImageStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    suspend fun read(): CacheUsage = withContext(dispatcher) {
        CacheUsage(
            articleBytes = database.articleContentDao().unsavedBytes(),
            imageBytes = imageCache.sizeBytes(),
            savedImageBytes = savedImages.sizeBytes()
        )
    }
}
