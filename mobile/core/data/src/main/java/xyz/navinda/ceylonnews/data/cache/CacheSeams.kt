package xyz.navinda.ceylonnews.data.cache

import okhttp3.Cache

/** What the settings screen needs to know about the HTTP cache. */
interface HttpCache {
    fun sizeBytes(): Long

    fun clear()
}

/** The image cache, expressed the same way so the settings screen can sum them. */
interface ImageCache {
    suspend fun sizeBytes(): Long

    suspend fun clear()
}

/** The OkHttp disk cache behind the small seam above. */
internal class OkHttpHttpCache(private val cache: Cache) : HttpCache {
    override fun sizeBytes(): Long = cache.size()

    override fun clear() {
        cache.evictAll()
    }
}
