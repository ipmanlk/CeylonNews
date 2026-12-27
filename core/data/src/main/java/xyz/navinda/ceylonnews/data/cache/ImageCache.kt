package xyz.navinda.ceylonnews.data.cache

/** The image cache, expressed the same way so the settings screen can sum them. */
interface ImageCache {
    suspend fun sizeBytes(): Long

    suspend fun clear()
}
