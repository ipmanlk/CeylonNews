package xyz.navinda.ceylonnews.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity

/** The converted article bodies, kept apart from the list rows. */
@Dao
interface ArticleContentDao {
    @Query("SELECT * FROM article_content WHERE article_id = :articleId")
    suspend fun byArticleId(articleId: String): ArticleContentEntity?

    @Query("SELECT * FROM article_content WHERE article_id = :articleId")
    fun observeByArticleId(articleId: String): Flow<ArticleContentEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(content: ArticleContentEntity)

    /**
     * Deletes cached bodies that belong to no saved article, so clearing the
     * cache never removes something the user kept. History entries keep their
     * list row in the articles table and refetch their body on open.
     */
    @Query(
        """
        DELETE FROM article_content
        WHERE article_id NOT IN (SELECT article_id FROM saved_articles)
        """
    )
    suspend fun deleteCached(): Int

    // CAST to BLOB so the sum counts bytes; LENGTH of text counts characters,
    // which under-reports Sinhala and Tamil bodies threefold.
    @Query(
        """
        SELECT COALESCE(SUM(
            LENGTH(CAST(blocks_json AS BLOB)) +
                LENGTH(CAST(COALESCE(content_text, '') AS BLOB))
        ), 0)
        FROM article_content
        WHERE article_id NOT IN (SELECT article_id FROM saved_articles)
        """
    )
    suspend fun cachedBytes(): Long
}
