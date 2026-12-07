package xyz.navinda.ceylonnews.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.SearchResultItem

/** Search results paged from the local FTS5 index. */
@Singleton
class SearchRepository @Inject constructor(private val database: CnDatabase) {
    private companion object {
        const val PAGE_SIZE = 20
        const val PREFETCH_DISTANCE = 3
    }

    fun pagingData(
        query: String,
        language: Language?,
        sourceIds: Set<String>
    ): Flow<PagingData<SearchResultItem>> {
        val safeMatch = FtsQuery.matchQuery(query)
        if (safeMatch.isBlank()) return flowOf(PagingData.empty())
        val config = PagingConfig(
            pageSize = PAGE_SIZE,
            prefetchDistance = PREFETCH_DISTANCE,
            enablePlaceholders = false
        )
        return Pager(config) {
            database.articleSearchDao().paging(
                matchQuery = safeMatch,
                titlePattern = FtsQuery.titlePattern(query),
                language = language?.code,
                sourceIds = sourceIds.toList().ifEmpty { listOf("") },
                allSources = if (sourceIds.isEmpty()) 1 else 0
            )
        }.flow
    }
}
