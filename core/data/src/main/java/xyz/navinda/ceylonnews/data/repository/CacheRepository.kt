package xyz.navinda.ceylonnews.data.repository

import androidx.room3.withWriteTransaction
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.cache.HttpCache
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.NoopSavedImageStore
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.db.CnDatabase

data class CacheUsage(
    val articleBytes: Long,
    val httpBytes: Long,
    val imageBytes: Long,
    val savedImageBytes: Long
) {
    val totalBytes: Long
        get() = articleBytes + httpBytes + imageBytes + savedImageBytes

    /** The bytes the clear action can actually reclaim. */
    val reclaimableBytes: Long
        get() = articleBytes + httpBytes + imageBytes
}

/**
 * The size and clearing rules for the Settings screen. The size is the HTTP
 * cache plus the image cache plus the cached article bodies the user could
 * reclaim; clearing removes exactly those and never touches saved articles,
 * read history or settings. File size and eviction run off the main thread.
 */
@Singleton
class CacheRepository @Inject constructor(
    private val database: CnDatabase,
    private val httpCache: HttpCache,
    private val imageCache: ImageCache,
    private val savedImages: SavedImageStore
) {
    constructor(database: CnDatabase, httpCache: HttpCache, imageCache: ImageCache) :
        this(database, httpCache, imageCache, NoopSavedImageStore)

    suspend fun sizeBytes(): Long = usage().totalBytes

    suspend fun usage(): CacheUsage = withContext(Dispatchers.IO) {
        CacheUsage(
            articleBytes = database.articleContentDao().cachedBytes(),
            httpBytes = httpCache.sizeBytes(),
            imageBytes = imageCache.sizeBytes(),
            savedImageBytes = savedImages.sizeBytes()
        )
    }

    suspend fun clear() {
        withContext(Dispatchers.IO) {
            httpCache.clear()
            imageCache.clear()
        }
        database.withWriteTransaction {
            // Keep the lightweight feed rows so a conditional publisher request
            // cannot leave the reader with an empty list after a 304.
            database.articleContentDao().deleteCached()
            database.articleSearchDao().clearIndex()
            database.articleSearchDao().rebuildIndex()
        }
    }

    suspend fun clearImageCache() = imageCache.clear()

    suspend fun clearHttpCache() = httpCache.clear()

    suspend fun imageCacheBytes(): Long = imageCache.sizeBytes()

    suspend fun httpCacheBytes(): Long = withContext(Dispatchers.IO) { httpCache.sizeBytes() }
}
