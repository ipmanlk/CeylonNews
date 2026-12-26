package xyz.navinda.ceylonnews.data.store

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

/** Saved stories and their folders. Saved rows keep their own copy of the card. */
@Dao
interface SavedArticleDao {
    @Upsert
    suspend fun save(saved: SavedArticleEntity)

    @Query("SELECT * FROM saved_articles WHERE article_id = :articleId")
    suspend fun byArticleId(articleId: String): SavedArticleEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM saved_articles WHERE article_id = :articleId)")
    fun observeIsSaved(articleId: String): Flow<Boolean>

    @Query("UPDATE saved_articles SET image_url = :imageUrl WHERE article_id = :articleId")
    suspend fun updateSavedImage(articleId: String, imageUrl: String)

    @Query("SELECT * FROM saved_articles ORDER BY saved_at DESC")
    suspend fun all(): List<SavedArticleEntity>

    /** The story ids saved now, used to keep their text and raw copies on cache clear. */
    @Query("SELECT article_id FROM saved_articles")
    suspend fun savedIds(): List<String>

    @Query(
        "SELECT * FROM saved_articles WHERE folder_id = :folderId ORDER BY saved_at DESC"
    )
    suspend fun inFolder(folderId: String): List<SavedArticleEntity>

    @Query("SELECT COUNT(*) FROM saved_articles")
    suspend fun count(): Int

    @Query("DELETE FROM saved_articles WHERE article_id = :articleId")
    suspend fun delete(articleId: String): Int

    @Query("UPDATE saved_articles SET folder_id = :folderId WHERE article_id = :articleId")
    suspend fun moveToFolder(articleId: String, folderId: String?): Int

    @Upsert
    suspend fun saveFolder(folder: FolderEntity)

    @Query("SELECT * FROM folders ORDER BY name")
    suspend fun folders(): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE folder_id = :folderId")
    suspend fun folder(folderId: String): FolderEntity?

    @Query("UPDATE folders SET name = :name WHERE folder_id = :folderId")
    suspend fun renameFolder(folderId: String, name: String): Int

    @Query("DELETE FROM folders WHERE folder_id = :folderId")
    suspend fun deleteFolder(folderId: String): Int
}

/** One read per story: the first time it was opened and the last time. */
@Dao
interface ReadHistoryDao {
    @Query("SELECT * FROM read_history WHERE article_row = :articleRow")
    suspend fun byRow(articleRow: Long): ReadHistoryEntity?

    @Query("SELECT * FROM read_history ORDER BY read_at DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ReadHistoryEntity>

    @Query("SELECT article_row FROM read_history WHERE article_row IN (:rows)")
    suspend fun readRows(rows: List<Long>): List<Long>

    @Query("SELECT article_row FROM read_history")
    fun observeRows(): Flow<List<Long>>

    @Query("SELECT COUNT(*) FROM read_history")
    suspend fun count(): Int

    /**
     * Records an open. The first read stays as it was, so a story read again does not
     * come back into an open feed.
     */
    @Query(
        """
        INSERT INTO read_history(article_row, first_read_at, read_at, scroll)
        VALUES(:articleRow, :readAt, :readAt, :scroll)
        ON CONFLICT(article_row) DO UPDATE SET
          read_at = excluded.read_at,
          scroll = COALESCE(excluded.scroll, read_history.scroll)
        """
    )
    suspend fun markRead(articleRow: Long, readAt: Long, scroll: Float?)

    @Query(
        "UPDATE read_history SET scroll = :scroll WHERE article_row = " +
            "(SELECT row_id FROM articles WHERE id = :articleId)"
    )
    suspend fun saveProgress(articleId: String, scroll: Float?)

    /** The saved scroll share of one story while it is unfinished. */
    @Query(
        "SELECT history.scroll FROM read_history history " +
            "INNER JOIN articles article ON article.row_id = history.article_row " +
            "WHERE article.id = :articleId"
    )
    fun observeScroll(articleId: String): Flow<Float?>

    @Query("DELETE FROM read_history WHERE article_row = :articleRow")
    suspend fun delete(articleRow: Long): Int

    @Query("DELETE FROM read_history")
    suspend fun clear(): Int
}
