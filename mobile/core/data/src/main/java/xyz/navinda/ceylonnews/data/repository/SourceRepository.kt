package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.SourceEntity
import xyz.navinda.ceylonnews.data.mapper.toEntity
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
    private val refreshMutex = Mutex()

    fun observeAll(): Flow<List<SourceEntity>> = database.sourceDao().observeAll()

    /**
     * Refreshes the complete source catalog when the cache has aged or a
     * caller requests a forced refresh.
     */
    suspend fun refresh(force: Boolean = false): Result<Unit> = refreshMutex.withLock {
        val dao = database.sourceDao()
        val now = clock.nowMillis()
        val fresh = !Freshness.isStale(dao.latestFetchedAt(), now, Freshness.SOURCES_MILLIS)
        if (!force && fresh) return@withLock Result.success(Unit)

        ApiCall.safe {
            api.sources(language = null, cacheControl = "no-cache".takeIf { force })
        }.map { envelope ->
            dao.replaceAll(envelope.items.map { it.toEntity(now) })
        }
    }
}
