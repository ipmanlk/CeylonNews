package xyz.navinda.ceylonnews.data.repository

import androidx.paging.ExperimentalPagingApi
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.SearchResultItem
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.paging.ListKey
import xyz.navinda.ceylonnews.data.paging.SearchRemoteMediator
import xyz.navinda.ceylonnews.data.time.Clock

/** Search results, paginated by the server cursor and ordered by the server's ranking. */
@Singleton
class SearchRepository @Inject constructor(
    private val api: CeylonNewsApi,
    private val database: CnDatabase,
    private val clock: Clock
) {
    private companion object {
        const val PAGE_SIZE = 20
        const val PREFETCH_DISTANCE = 3
    }

    @OptIn(ExperimentalPagingApi::class)
    fun pagingData(
        query: String,
        language: Language?,
        sourceIds: Set<String>
    ): Flow<PagingData<SearchResultItem>> {
        val listKey = ListKey.search(language?.code, query, sourceIds)
        val config = PagingConfig(
            pageSize = PAGE_SIZE,
            prefetchDistance = PREFETCH_DISTANCE,
            enablePlaceholders = false
        )
        val mediator = SearchRemoteMediator(
            api = api,
            database = database,
            clock = clock,
            listKey = listKey,
            query = query,
            language = language?.code,
            sourceIds = sourceIds.toList()
        )
        return Pager(config, remoteMediator = mediator) {
            database.searchDao().paging(listKey)
        }.flow
    }
}
