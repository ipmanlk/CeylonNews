package xyz.navinda.ceylonnews.data.cache

/** Keeps the image copy next to a saved article until the user unsaves it. */
interface SavedImageStore {
    suspend fun pin(articleId: String, imageUrl: String, referer: String?): String?

    suspend fun unpin(articleId: String)

    suspend fun pruneOrphans(savedArticleIds: Set<String>)

    suspend fun sizeBytes(): Long

    suspend fun clearAll()
}

internal object NoopSavedImageStore : SavedImageStore {
    override suspend fun pin(articleId: String, imageUrl: String, referer: String?): String? = null

    override suspend fun unpin(articleId: String) = Unit

    override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit

    override suspend fun sizeBytes(): Long = 0L

    override suspend fun clearAll() = Unit
}
