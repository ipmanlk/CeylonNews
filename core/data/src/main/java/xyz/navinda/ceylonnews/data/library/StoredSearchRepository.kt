package xyz.navinda.ceylonnews.data.library

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.SearchResultItem
import xyz.navinda.ceylonnews.data.store.ArticleSearchDao
import xyz.navinda.ceylonnews.data.store.NewsDatabase

/** Search results paged over the new store's FTS5 table, keyed by story row. */
@Singleton
class StoredSearchRepository @Inject constructor(private val database: NewsDatabase) {
    private companion object {
        const val PAGE_SIZE = 20
        const val PREFETCH_DISTANCE = 3
    }

    /**
     * Results for [query] narrowed by [language] and [sourceIds]. An empty source
     * set searches every source. A query with no searchable letters or digits
     * gives an empty page rather than reaching the FTS parser.
     */
    fun pagingData(
        query: String,
        language: Language?,
        sourceIds: Set<String>
    ): Flow<PagingData<SearchResultItem>> {
        val match = StoredFtsQuery.matchQuery(query)
        if (match.isBlank()) return flowOf(PagingData.empty())
        val dao = database.articleSearchDao()
        val config = PagingConfig(
            pageSize = PAGE_SIZE,
            prefetchDistance = PREFETCH_DISTANCE,
            enablePlaceholders = false
        )
        return Pager(config) {
            StoredSearchPagingSource(
                dao = dao,
                matchQuery = match,
                language = language?.code,
                sourceIds = sourceIds.toList().ifEmpty { listOf("") },
                allSources = if (sourceIds.isEmpty()) 1 else 0
            )
        }.flow
    }

    /** The first page as a list, for callers that need one bounded answer. */
    suspend fun search(
        query: String,
        language: Language?,
        sourceIds: Set<String>,
        limit: Int = PAGE_SIZE
    ): List<SearchResultItem> {
        val match = StoredFtsQuery.matchQuery(query)
        if (match.isBlank() || limit <= 0) return emptyList()
        return database.articleSearchDao().searchPage(
            matchQuery = match,
            language = language?.code,
            sourceIds = sourceIds.toList().ifEmpty { listOf("") },
            allSources = if (sourceIds.isEmpty()) 1 else 0,
            limit = limit,
            offset = 0
        ).map { hit -> SearchResultItem(hit.article.toArticleEntity(), hit.snippet) }
    }
}

/** Pages over ranked FTS hits without holding any cursor state. */
private class StoredSearchPagingSource(
    private val dao: ArticleSearchDao,
    private val matchQuery: String,
    private val language: String?,
    private val sourceIds: List<String>,
    private val allSources: Int
) : PagingSource<Int, SearchResultItem>() {
    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, SearchResultItem> {
        val offset = params.key ?: 0
        return try {
            val hits = dao.searchPage(
                matchQuery = matchQuery,
                language = language,
                sourceIds = sourceIds,
                allSources = allSources,
                limit = params.loadSize,
                offset = offset
            )
            val nextKey = if (hits.size < params.loadSize) null else offset + hits.size
            LoadResult.Page(
                data = hits.map { hit ->
                    SearchResultItem(hit.article.toArticleEntity(), hit.snippet)
                },
                prevKey = if (offset > 0) maxOf(0, offset - params.loadSize) else null,
                nextKey = nextKey
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            LoadResult.Error(error)
        }
    }

    override fun getRefreshKey(state: PagingState<Int, SearchResultItem>): Int? = null
}
