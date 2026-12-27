package xyz.navinda.ceylonnews.data.settings

import javax.inject.Inject
import xyz.navinda.ceylonnews.data.model.CacheUsage
import xyz.navinda.ceylonnews.data.store.StoreCacheClear
import xyz.navinda.ceylonnews.data.store.StoreReset
import xyz.navinda.ceylonnews.data.store.StoreUsage

/** The storage actions the Settings screen offers. */
class StorageSettings @Inject constructor(
    private val usage: StoreUsage,
    private val cacheClear: StoreCacheClear,
    private val storeReset: StoreReset
) {
    suspend fun usage(): CacheUsage = usage.read()

    /** Frees cached text and images; stories, saved stories and history stay. */
    suspend fun clearCache() {
        cacheClear.run()
    }

    /** Removes everything and returns to the language choice. */
    suspend fun reset() {
        storeReset.run()
    }
}
