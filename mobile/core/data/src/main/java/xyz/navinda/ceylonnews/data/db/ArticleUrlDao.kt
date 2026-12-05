package xyz.navinda.ceylonnews.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import xyz.navinda.ceylonnews.data.db.entity.ArticleUrlEntity

/** Resolves publisher and canonical URLs to one local article row. */
@Dao
interface ArticleUrlDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfNew(url: ArticleUrlEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIfNew(urls: List<ArticleUrlEntity>)

    @Query("SELECT article_id FROM article_urls WHERE normalized_url = :url")
    suspend fun articleId(url: String): String?

    @Query("DELETE FROM article_urls WHERE article_id = :articleId")
    suspend fun deleteForArticle(articleId: String)

    /** Every known URL for one publisher-language, used to spot duplicate pages. */
    @Query(
        """
        SELECT u.normalized_url FROM article_urls u
        JOIN articles a ON a.id = u.article_id
        WHERE a.source_id = :sourceId AND a.language = :language
        """
    )
    suspend fun urlsFor(sourceId: String, language: String): List<String>
}
