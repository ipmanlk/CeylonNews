package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.db.CnDatabase

/** Drops per-publisher state for sources the active catalog no longer lists. */
@Singleton
class SourceCatalogCleaner @Inject constructor(private val database: CnDatabase) {
    suspend fun pruneTo(sourceIds: List<String>) {
        if (sourceIds.isEmpty()) return
        database.sourceStateDao().deleteMissingSources(sourceIds)
        database.sourceQuotaDao().deleteMissing(sourceIds)
    }
}
