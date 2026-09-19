package xyz.navinda.ceylonnews.data.repository

import androidx.room3.withWriteTransaction
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.cache.HttpCache
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.db.CnDatabase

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
    private val imageCache: ImageCache
) {
    suspend fun sizeBytes(): Long = withContext(Dispatchers.IO) {
        httpCache.sizeBytes() +
            imageCache.sizeBytes() +
            database.articleContentDao().cachedBytes()
    }

    suspend fun clear() {
        withContext(Dispatchers.IO) {
            httpCache.clear()
            imageCache.clear()
        }
        database.withWriteTransaction {
            database.articleContentDao().deleteCached()
            database.articleDao().deleteCached()
            // The list bookkeeping refers to rows that were just removed and to
            // results the user can rebuild with one search, so it goes too.
            database.feedMetaDao().clearAll()
            database.searchDao().clearAll()
            database.remoteKeyDao().clearAll()
        }
    }
}
