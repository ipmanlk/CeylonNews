package xyz.navinda.ceylonnews.data.store

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.SearchResultItem

/** Search over the new store's FTS table, scoped by language and source. */
class StoredSearchRepository(private val database: NewsDatabase) {
    suspend fun search(
        query: String,
        language: Language?,
        sourceIds: Set<String>,
        limit: Int = 50
    ): List<SearchHit> {
        val safe = query.trim()
        if (safe.length < 3) return emptyList()
        return database.articleSearchDao().search(
            matchQuery = safe,
            language = language?.code,
            pipelines = sourceIds.toList(),
            allPipelines = if (sourceIds.isEmpty()) 1 else 0,
            limit = limit
        )
    }
}
