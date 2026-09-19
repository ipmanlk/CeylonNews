package xyz.navinda.ceylonnews.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.paging.FeedRemoteMediator
import xyz.navinda.ceylonnews.data.paging.ListKey
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * The home feed. It returns cached rows from Room and lets the mediator fetch
 * new pages; a different filter set builds a different list with its own cursor
 * bookkeeping.
 */
@Singleton
class FeedRepository @Inject constructor(
    private val api: CeylonNewsApi,
    private val database: CnDatabase,
    private val clock: Clock
) {
    private companion object {
        const val PAGE_SIZE = 10
        const val PREFETCH_DISTANCE = 3
    }

    @OptIn(androidx.paging.ExperimentalPagingApi::class)
    fun pagingData(
        language: Language,
        sourceIds: Set<String>,
        hideRead: Boolean
    ): Flow<PagingData<FeedItem>> {
        val listKey = ListKey.feed(language.code, sourceIds)
        val config = PagingConfig(
            pageSize = PAGE_SIZE,
            prefetchDistance = PREFETCH_DISTANCE,
            enablePlaceholders = false
        )
        val mediator = FeedRemoteMediator(
            api = api,
            database = database,
            clock = clock,
            listKey = listKey,
            language = language.code,
            sourceIds = sourceIds.toList()
        )
        return Pager(config, remoteMediator = mediator) {
            database.articleDao().feedPaging(
                language = language.code,
                sourceIds = sourceIds.toList(),
                allSources = if (sourceIds.isEmpty()) 1 else 0,
                hideRead = if (hideRead) 1 else 0
            )
        }.flow
    }
}
