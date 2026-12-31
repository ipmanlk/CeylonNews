package xyz.navinda.ceylonnews.data.article

/**
 * The article work cleanup and cache clearing share with [ArticleService]. Keeping it a
 * small interface lets the store rules run against a fake in tests, without a network,
 * a browser or a database of downloaded pages.
 */
interface ArticleMaintenance {
    /** Applies the raw-copy age, count and byte limits. */
    suspend fun cleanRaw(): RawCleanupReport

    /** Removes the raw copies of unsaved stories, keeping the saved ones. */
    suspend fun clearUnsavedRaw(): RawCleanupReport

    /** Deletes the named raw files after their rows have gone. */
    suspend fun deleteRawFiles(names: List<String>)

    /** Repairs stale stored bodies from their raw copies. This never downloads. */
    suspend fun reprocess(limit: Int): ReprocessReport

    /** Deletes every raw file in the raw directory, including files no row names. */
    suspend fun clearRawDirectory(): RawCleanupReport
}
