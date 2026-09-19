package xyz.navinda.ceylonnews.data.db

import androidx.paging.PagingSource
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Query
import androidx.room3.Upsert
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

/**
 * The article reads and writes the repositories use. Reads are Flows so a row
 * written by a refresh repaints the screen without the screen polling.
 */
@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
interface ArticleDao {
    @Query("SELECT * FROM articles ORDER BY ingested_at DESC, id DESC")
    fun feed(): Flow<List<ArticleEntity>>

    @Query(
        """
        SELECT a.*, EXISTS(SELECT 1 FROM read_history h WHERE h.article_id = a.id) AS is_read
        FROM articles a
        WHERE language = :language
          AND (:allSources = 1 OR source_id IN (:sourceIds))
          AND (:hideRead = 0 OR NOT EXISTS(SELECT 1 FROM read_history h WHERE h.article_id = a.id))
        ORDER BY ingested_at DESC, id DESC
        """
    )
    fun feedPaging(
        language: String,
        sourceIds: List<String>,
        allSources: Int,
        hideRead: Int
    ): PagingSource<Int, FeedItem>

    @Query("SELECT * FROM articles WHERE id = :id")
    suspend fun byId(id: String): ArticleEntity?

    /** The newest cached articles for the headlines widget. */
    @Query("SELECT * FROM articles ORDER BY ingested_at DESC, id DESC LIMIT :limit")
    suspend fun latest(limit: Int): List<ArticleEntity>

    @Query("SELECT * FROM articles WHERE id = :id")
    fun observeById(id: String): Flow<ArticleEntity?>

    @Query("SELECT COUNT(*) FROM articles")
    suspend fun count(): Int

    @Upsert
    suspend fun upsertAll(articles: List<ArticleEntity>)

    /**
     * The detail freshness and reading-estimate stamps for the given ids, so a
     * summary write can carry stored detail data over instead of clearing it.
     */
    @Query(
        "SELECT id AS id, content_fetched_at AS contentFetchedAt, " +
            "word_count AS wordCount FROM articles WHERE id IN (:ids)"
    )
    suspend fun contentStamps(ids: List<String>): List<ArticleContentStamp>

    @Query("UPDATE articles SET content_fetched_at = :fetchedAt WHERE id = :id")
    suspend fun markContentFetched(id: String, fetchedAt: Long)

    @Query("DELETE FROM articles")
    suspend fun deleteAll(): Int

    /**
     * Deletes every cached article row the user did not save and has not read.
     * Clearing the cache must never remove something the user kept.
     */
    @Query(
        """
        DELETE FROM articles
        WHERE id NOT IN (SELECT article_id FROM saved_articles)
          AND id NOT IN (SELECT article_id FROM read_history)
        """
    )
    suspend fun deleteCached(): Int

    /**
     * Drops cached rows older than the cutoff, but never a row the user saved or
     * read. The newest [keep] rows are always kept.
     */
    @Query(
        """
        DELETE FROM articles
        WHERE fetched_at < :cutoff
          AND id NOT IN (SELECT article_id FROM saved_articles)
          AND id NOT IN (SELECT article_id FROM read_history)
          AND id NOT IN (
              SELECT id FROM articles ORDER BY fetched_at DESC LIMIT :keep
          )
        """
    )
    suspend fun prune(cutoff: Long, keep: Int): Int
}
