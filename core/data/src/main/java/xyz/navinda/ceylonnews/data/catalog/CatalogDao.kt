package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.Dao
import androidx.room3.Query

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
