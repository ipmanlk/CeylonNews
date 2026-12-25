package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction

/**
 * Writes a story together with its keys and search row in one transaction. An existing
 * story keeps its row identity, which the feed session and search depend on.
 */
class ArticleWriter(private val database: NewsDatabase) {
    private val articles = database.articleDao()
    private val search = database.articleSearchDao()

    /** Inserts a new story or updates the row with the same opaque id. */
    suspend fun insertOrUpdate(article: StoredArticleEntity): Long =
        database.withWriteTransaction { upsert(article) }

    /**
     * Inserts or updates the story, adds its keys and rewrites the search row. A null
     * [searchText] keeps the body text already indexed; an empty one clears it.
     */
    suspend fun saveStory(
        article: StoredArticleEntity,
        keys: List<String>,
        searchText: String? = null
    ): Long = database.withWriteTransaction {
        val rowId = upsert(article)
        keys.forEach { articles.insertKey(ArticleKeyEntity(it, rowId)) }
        val text = searchText ?: search.searchTextFor(rowId).orEmpty()
        search.deleteRow(rowId)
        search.insertRow(rowId, article.title, article.excerpt.orEmpty(), text)
        rowId
    }

    /** Writes the search text of an existing story after its body was read again. */
    suspend fun replaceSearchText(rowId: Long, searchText: String) {
        database.withWriteTransaction {
            val article = articles.byRowId(rowId)
            if (article != null) {
                search.deleteRow(rowId)
                search.insertRow(rowId, article.title, article.excerpt.orEmpty(), searchText)
            }
        }
    }

    /** Removes one story, its keys, body and search row. */
    suspend fun deleteStory(rowId: Long) {
        database.withWriteTransaction {
            search.deleteRow(rowId)
            articles.deleteRow(rowId)
        }
    }

    /** Removes several stories in one transaction, with their search rows. */
    suspend fun deleteStories(rowIds: List<Long>) {
        if (rowIds.isEmpty()) return
        database.withWriteTransaction {
            search.deleteRows(rowIds)
            articles.deleteRows(rowIds)
        }
    }

    private suspend fun upsert(article: StoredArticleEntity): Long {
        val existing = articles.rowIdById(article.articleId)
        return if (existing == null) {
            articles.insert(article)
        } else {
            articles.update(article.copy(rowId = existing))
            existing
        }
    }
}
