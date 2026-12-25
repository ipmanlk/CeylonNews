package xyz.navinda.ceylonnews.data.store

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert

/** Article bodies and the untouched copies used to reprocess them. */
@Dao
interface ArticleContentDao {
    @Upsert
    suspend fun saveBody(body: ArticleBodyEntity)

    @Query("SELECT * FROM article_bodies WHERE article_row = :articleRow")
    suspend fun bodyFor(articleRow: Long): ArticleBodyEntity?

    @Query("SELECT text FROM article_bodies WHERE article_row = :articleRow")
    suspend fun textFor(articleRow: Long): String?

    @Query("DELETE FROM article_bodies WHERE article_row = :articleRow")
    suspend fun deleteBody(articleRow: Long): Int

    @Upsert
    suspend fun saveRaw(raw: ArticleRawEntity)

    @Query("SELECT * FROM article_raw WHERE article_row = :articleRow")
    suspend fun rawFor(articleRow: Long): ArticleRawEntity?

    @Query("DELETE FROM article_raw WHERE article_row = :articleRow")
    suspend fun deleteRaw(articleRow: Long): Int

    @Query("SELECT article_row FROM article_bodies ORDER BY bytes DESC LIMIT :limit")
    suspend fun largestBodies(limit: Int): List<Long>
}
