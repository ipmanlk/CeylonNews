package xyz.navinda.ceylonnews.data.store

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.cache.HttpCache
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.model.CacheUsage

/** Measures the storage row in Settings. Saved stories are not counted as cache. */
class StoreUsage(
    private val database: NewsDatabase,
    private val httpCache: HttpCache,
    private val imageCache: ImageCache,
    private val savedImages: SavedImageStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    suspend fun read(): CacheUsage = withContext(dispatcher) {
        CacheUsage(
            articleBytes = database.articleContentDao().unsavedBytes(),
            httpBytes = httpCache.sizeBytes(),
            imageBytes = imageCache.sizeBytes(),
            savedImageBytes = savedImages.sizeBytes()
        )
    }
}
