package xyz.navinda.ceylonnews.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.Language

/** Returns cached rows from Room for the selected local feed filters. */
@Singleton
class FeedRepository @Inject constructor(private val database: CnDatabase) {
    private companion object {
        const val PAGE_SIZE = 30
        const val PREFETCH_DISTANCE = 10
    }

    /** The absolute paging position of [articleId] under the same feed filters. */
    suspend fun positionOf(
        language: Language,
        sourceIds: Set<String>?,
        hideRead: Boolean,
        articleId: String
    ): Int = database.articleDao().feedPosition(
        language = language.code,
        sourceIds = sourceIds?.toList() ?: emptyList(),
        allSources = if (sourceIds == null) 1 else 0,
        hideRead = if (hideRead) 1 else 0,
        articleId = articleId
    )

    suspend fun newFeedStories(
        language: String,
        sourceIds: Set<String>?,
        after: Long,
        limit: Int = 50
    ): List<ArticleEntity> = database.articleDao().newFeedStories(
        language = language,
        sourceIds = sourceIds?.toList() ?: emptyList(),
        allSources = if (sourceIds == null) 1 else 0,
        after = after,
        limit = limit
    )

    suspend fun newFeedStoryCount(
        language: String,
        sourceIds: Set<String>?,
        after: Long
    ): Int = database.articleDao().newFeedStoryCount(
        language = language,
        sourceIds = sourceIds?.toList() ?: emptyList(),
        allSources = if (sourceIds == null) 1 else 0,
        after = after
    )

    suspend fun newestFeedFirstSeen(
        language: String,
        sourceIds: Set<String>?,
        after: Long
    ): Long? = database.articleDao().newestFeedFirstSeen(
        language = language,
        sourceIds = sourceIds?.toList() ?: emptyList(),
        allSources = if (sourceIds == null) 1 else 0,
        after = after
    )

    /** True when the selected feed has read stories to show with Hide read off. */
    fun hasReadStories(language: Language, sourceIds: Set<String>?): Flow<Boolean> =
        database.articleDao().hasReadStories(
            language = language.code,
            sourceIds = sourceIds?.toList() ?: emptyList(),
            allSources = if (sourceIds == null) 1 else 0
        )

    fun pagingData(
        language: Language,
        sourceIds: Set<String>?,
        hideRead: Boolean
    ): Flow<PagingData<FeedItem>> {
        val config = PagingConfig(
            pageSize = PAGE_SIZE,
            prefetchDistance = PREFETCH_DISTANCE,
            // A local feed query is cheap, so the first load covers two pages.
            // The reader then scrolls through a stable list instead of meeting
            // a page boundary while the first screens are still settling.
            initialLoadSize = PAGE_SIZE * 2,
            // Placeholders keep the absolute feed position valid while an
            // archive insert refreshes the pager; without them a deep reader
            // clamps to the first loaded page and loses their place.
            enablePlaceholders = true
        )
        return Pager(config) {
            database.articleDao().feedPaging(
                language = language.code,
                sourceIds = sourceIds?.toList() ?: emptyList(),
                allSources = if (sourceIds == null) 1 else 0,
                hideRead = if (hideRead) 1 else 0
            )
        }.flow
    }
}
