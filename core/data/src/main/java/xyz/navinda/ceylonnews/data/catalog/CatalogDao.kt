package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import xyz.navinda.ceylonnews.data.store.ArticleKeyEntity

/**
 * The writes a bundle activation makes across pipelines. Room keeps them in one
 * transaction with the caller, so a rename either moves everything or nothing.
 */
@Dao
interface CatalogDao {
    @Query(
        """
        UPDATE articles SET
          pipeline_id = :to,
          source_id = :sourceId,
          source_name = :sourceName,
          language = :language
        WHERE pipeline_id = :from
        """
    )
    suspend fun moveArticles(
        from: String,
        to: String,
        sourceId: String,
        sourceName: String,
        language: String
    ): Int

    @Query("UPDATE coverage SET pipeline_id = :to WHERE pipeline_id = :from")
    suspend fun moveCoverage(from: String, to: String): Int

    /** Follows a rename in the rejections that carry URL keys. */
    @Query("UPDATE rejected SET pipeline_id = :to WHERE pipeline_id = :from")
    suspend fun moveRejectedPipeline(from: String, to: String): Int

    @Query("DELETE FROM coverage WHERE pipeline_id = :pipelineId")
    suspend fun deleteCoverage(pipelineId: String): Int

    @Query("DELETE FROM rejected WHERE pipeline_id = :pipelineId")
    suspend fun deleteRejected(pipelineId: String): Int

    @Query("DELETE FROM recipe_state")
    suspend fun clearRecipeState(): Int

    @Query("UPDATE saved_articles SET article_id = :to WHERE article_id = :from")
    suspend fun moveSavedArticle(from: String, to: String): Int

    @Query("UPDATE article_keys SET article_row = :to WHERE article_row = :from")
    suspend fun moveKeys(from: Long, to: Long): Int

    /** Every key of a pipeline's stories, so a moved host can rewrite its URL keys. */
    @Query(
        """
        SELECT article_keys.key, article_keys.article_row FROM article_keys
        INNER JOIN articles ON articles.row_id = article_keys.article_row
        WHERE articles.pipeline_id = :pipelineId
        """
    )
    suspend fun keysForPipeline(pipelineId: String): List<ArticleKeyEntity>

    @Query("DELETE FROM article_keys WHERE key = :key")
    suspend fun deleteKey(key: String): Int

    /** The owners of the given keys, including keys that belong to another pipeline. */
    @Query("SELECT key, article_row FROM article_keys WHERE key IN (:keys)")
    suspend fun keyOwners(keys: List<String>): List<ArticleKeyEntity>

    @Query("DELETE FROM article_keys WHERE key IN (:keys)")
    suspend fun deleteKeys(keys: List<String>): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putKeys(keys: List<ArticleKeyEntity>)

    @Query(
        """
        INSERT OR REPLACE INTO read_history(article_row, first_read_at, read_at, scroll)
        VALUES(:row, :firstReadAt, :readAt, :scroll)
        """
    )
    suspend fun writeReadHistory(
        row: Long,
        firstReadAt: Long,
        readAt: Long,
        scroll: Float?
    )

    @Query("DELETE FROM read_history WHERE article_row = :row")
    suspend fun deleteReadHistory(row: Long): Int
}
