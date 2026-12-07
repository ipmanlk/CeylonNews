package xyz.navinda.ceylonnews.data.db

import androidx.paging.PagingSource
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import xyz.navinda.ceylonnews.data.db.entity.ArticleSearchMapEntity
import xyz.navinda.ceylonnews.data.model.SearchResultItem

/** Owns the stable row ids and the standalone article FTS index. */
@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
interface ArticleSearchDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun ensureMapRow(row: ArticleSearchMapEntity)

    @Query("SELECT rowid FROM article_search_map WHERE article_id = :articleId")
    suspend fun rowId(articleId: String): Long?

    @Query("DELETE FROM articles_fts WHERE rowid = :rowId")
    suspend fun deleteIndexRow(rowId: Long)

    @Query(
        "INSERT INTO articles_fts(rowid, title, excerpt, search_text) " +
            "VALUES(:rowId, :title, :excerpt, :searchText)"
    )
    suspend fun insertIndexRow(rowId: Long, title: String, excerpt: String, searchText: String)

    @Query("DELETE FROM articles_fts")
    suspend fun clearIndex()

    @Query(
        """
        INSERT INTO articles_fts(rowid, title, excerpt, search_text)
        SELECT m.rowid, a.title, COALESCE(a.excerpt, ''),
          substr(COALESCE(c.content_text, a.excerpt, ''), 1, 500)
        FROM article_search_map m
        INNER JOIN articles a ON a.id = m.article_id
        LEFT JOIN article_content c ON c.article_id = a.id
        """
    )
    suspend fun rebuildIndex()

    @Query(
        """
        SELECT a.*, COALESCE(matched.snippet, a.excerpt, '') AS snippet
        FROM article_search_map m
        INNER JOIN articles a ON a.id = m.article_id
        LEFT JOIN (
          SELECT rowid,
            snippet(articles_fts, 2, '', '', '…', 10) AS snippet,
            bm25(articles_fts) AS score
          FROM articles_fts
          WHERE articles_fts MATCH :matchQuery
        ) matched ON matched.rowid = m.rowid
        WHERE (matched.rowid IS NOT NULL OR a.title LIKE :titlePattern ESCAPE '\')
          AND (:language IS NULL OR a.language = :language)
          AND (:allSources = 1 OR a.source_id IN (:sourceIds))
        ORDER BY COALESCE(matched.score, 1000000), a.sort_at DESC, a.id DESC
        """
    )
    fun paging(
        matchQuery: String,
        titlePattern: String,
        language: String?,
        sourceIds: List<String>,
        allSources: Int
    ): PagingSource<Int, SearchResultItem>
}
