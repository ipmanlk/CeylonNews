package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction

/** A key that already named another story, so the refresh service can merge the two. */
data class KeyConflict(val key: String, val ownerRowId: Long)

/** What a story write did: the row it kept and the keys another story already owned. */
data class StorySave(val rowId: Long, val conflicts: List<KeyConflict> = emptyList())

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
     * Inserts or updates the story, adds its keys and rewrites the search row. A key that
     * already names another story is returned instead of stored, so the caller can merge
     * the two stories. A null [searchText] keeps the body text already indexed; an empty
     * one clears it.
     */
    suspend fun saveStory(
        article: StoredArticleEntity,
        keys: List<String>,
        searchText: String? = null
    ): StorySave = database.withWriteTransaction {
        val rowId = upsert(article)
        val conflicts = keys.mapNotNull { key ->
            val owner = articles.rowIdForKey(key)
            if (owner == null) {
                articles.insertKey(ArticleKeyEntity(key, rowId))
                null
            } else if (owner == rowId) {
                null
            } else {
                KeyConflict(key, owner)
            }
        }
        val text = searchText ?: search.searchTextFor(rowId).orEmpty()
        search.deleteRow(rowId)
        search.insertRow(rowId, article.title, article.excerpt.orEmpty(), text)
        StorySave(rowId, conflicts)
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
