package xyz.navinda.ceylonnews.data.store

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Query

/** One search result: the stored story plus a highlighted snippet. */
data class SearchHit(
    @Embedded
    val article: StoredArticleEntity,
    @ColumnInfo(name = "snippet")
    val snippet: String
)

/** The standalone search index. Its rowid is always [StoredArticleEntity.rowId]. */
@Dao
interface ArticleSearchDao {
    @Query(
        "INSERT INTO articles_fts(rowid, title, excerpt, search_text) " +
            "VALUES(:rowId, :title, :excerpt, :searchText)"
    )
    suspend fun insertRow(rowId: Long, title: String, excerpt: String, searchText: String)

    @Query("DELETE FROM articles_fts WHERE rowid = :rowId")
    suspend fun deleteRow(rowId: Long): Int

    @Query("DELETE FROM articles_fts WHERE rowid IN (:rowIds)")
    suspend fun deleteRows(rowIds: List<Long>): Int

    @Query("DELETE FROM articles_fts")
    suspend fun clear(): Int

    /** Rewrites the card columns of one search row, keeping its body text. */
    @Query("UPDATE articles_fts SET title = :title, excerpt = :excerpt WHERE rowid = :rowId")
    suspend fun updateCard(rowId: Long, title: String, excerpt: String): Int

    /** Clear cache drops the indexed body text of unsaved stories, keeping their card text. */
    @Query(
        """
        UPDATE articles_fts SET search_text = ''
        WHERE rowid NOT IN (
          SELECT a.row_id FROM articles a
          INNER JOIN saved_articles s ON s.article_id = a.id
        )
        """
    )
    suspend fun clearUnsavedSearchText(): Int

    @Query("SELECT search_text FROM articles_fts WHERE rowid = :rowId")
    suspend fun searchTextFor(rowId: Long): String?

    /** Search over stored stories narrowed by pipeline ids, as the store tests use. */
    @Query(
        """
        SELECT a.*, matched.snippet AS snippet
        FROM articles a
        INNER JOIN (
          SELECT rowid,
            snippet(articles_fts, 2, '', '', '…', 10) AS snippet,
            bm25(articles_fts) AS score
          FROM articles_fts
          WHERE articles_fts MATCH :matchQuery
        ) matched ON matched.rowid = a.row_id
        WHERE (:language IS NULL OR a.language = :language)
          AND (:allPipelines = 1 OR a.pipeline_id IN (:pipelines))
        ORDER BY matched.score, a.sort_at DESC, a.row_id DESC
        LIMIT :limit
        """
    )
    suspend fun search(
        matchQuery: String,
        language: String?,
        pipelines: List<String>,
        allPipelines: Int,
        limit: Int
    ): List<SearchHit>

    /**
     * Search over stored stories, using the Sinhala and Tamil tokenizer settings.
     * The result rows come in rank order and pages continue by offset.
     */
    @Query(
        """
        SELECT a.*, matched.snippet AS snippet
        FROM articles a
        INNER JOIN (
          SELECT rowid,
            snippet(articles_fts, 2, '', '', '…', 10) AS snippet,
            bm25(articles_fts) AS score
          FROM articles_fts
          WHERE articles_fts MATCH :matchQuery
        ) matched ON matched.rowid = a.row_id
        WHERE (:language IS NULL OR a.language = :language)
          AND (:allSources = 1 OR a.source_id IN (:sourceIds))
        ORDER BY matched.score, a.sort_at DESC, a.row_id DESC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun searchPage(
        matchQuery: String,
        language: String?,
        sourceIds: List<String>,
        allSources: Int,
        limit: Int,
        offset: Int
    ): List<SearchHit>
}
