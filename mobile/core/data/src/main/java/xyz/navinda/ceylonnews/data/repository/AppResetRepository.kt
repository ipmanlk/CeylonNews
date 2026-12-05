package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.settings.SettingsRepository

/**
 * The Settings screen's reset. It removes every cached and user row, empties the
 * stored preferences and leaves the app at the language gate.
 */
@Singleton
class AppResetRepository @Inject constructor(
    private val database: CnDatabase,
    private val settings: SettingsRepository,
    private val cacheRepository: CacheRepository,
    private val savedImages: SavedImageStore,
    private val generation: IngestGeneration
) {
    suspend fun reset() {
        generation.invalidateDatabase()
        cacheRepository.clear()
        database.clearAllTables()
        savedImages.clearAll()
        settings.reset()
    }
}
