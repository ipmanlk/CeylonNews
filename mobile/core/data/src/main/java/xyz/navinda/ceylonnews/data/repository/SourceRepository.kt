package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.SourceEntity
import xyz.navinda.ceylonnews.data.mapper.toEntity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.network.ApiCall
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.paging.Freshness
import xyz.navinda.ceylonnews.data.time.Clock

/** The cached source list that fills the filter row and validates saved filters. */
@Singleton
class SourceRepository @Inject constructor(
    private val api: CeylonNewsApi,
    private val database: CnDatabase,
    private val clock: Clock
) {
    fun observeAll(): Flow<List<SourceEntity>> = database.sourceDao().observeAll()

    /**
     * Refreshes the source list when the requested language is not covered by
     * the cached rows or the cache has aged past its window.
     */
    suspend fun refresh(language: Language?): Result<Unit> {
        val dao = database.sourceDao()
        val now = clock.nowMillis()
        val requested = language?.code
        val covered = requested == null || dao.all().any { source ->
            source.languages.split(',').any { it.trim() == requested }
        }
        val fresh = !Freshness.isStale(dao.latestFetchedAt(), now, Freshness.SOURCES_MILLIS)
        if (covered && fresh) return Result.success(Unit)

        return ApiCall.safe { api.sources(requested) }.map { envelope ->
            dao.upsertAll(envelope.items.map { it.toEntity(now) })
        }
    }
}
