package xyz.navinda.ceylonnews.data.store

import androidx.paging.PagingSource
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Embedded
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.library.HistoryEntry
import xyz.navinda.ceylonnews.data.library.HistoryTitle

/** One stored story with the progress it resumes at. */
data class StoredResumeRow(
    @Embedded
    val article: StoredArticleEntity,
    @ColumnInfo(name = "scroll")
    val scroll: Float
)

/** Saved stories and their folders. Saved rows keep their own copy of the card. */
@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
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

    @Query("UPDATE saved_articles SET folder_id = :folderId WHERE article_id IN (:ids)")
    suspend fun moveManyToFolder(ids: List<String>, folderId: String?)

    @Query("UPDATE saved_articles SET folder_id = NULL WHERE folder_id = :folderId")
    suspend fun unfileFolder(folderId: String): Int

    @Query(
        "SELECT * FROM saved_articles WHERE (:folderId IS NULL OR folder_id = :folderId) " +
            "ORDER BY saved_at DESC"
    )
    fun savedPaging(folderId: String?): PagingSource<Int, SavedArticleEntity>

    @Query(
        "SELECT * FROM saved_articles WHERE (:folderId IS NULL OR folder_id = :folderId) " +
            "ORDER BY saved_at ASC"
    )
    fun savedPagingOldest(folderId: String?): PagingSource<Int, SavedArticleEntity>

    @Query(
        "SELECT * FROM saved_articles WHERE (:folderId IS NULL OR folder_id = :folderId) " +
            "ORDER BY COALESCE(published_at, ingested_at) DESC, saved_at DESC"
    )
    fun savedPagingPublished(folderId: String?): PagingSource<Int, SavedArticleEntity>

    @Query(
        "SELECT * FROM saved_articles WHERE (:folderId IS NULL OR folder_id = :folderId)"
    )
    suspend fun savedForFolder(folderId: String?): List<SavedArticleEntity>

    @Query("SELECT title FROM saved_articles ORDER BY saved_at DESC LIMIT 50")
    fun observeSavedTitles(): Flow<List<String>>

    @Upsert
    suspend fun saveFolder(folder: FolderEntity)

    @Query("SELECT * FROM folders ORDER BY name")
    suspend fun folders(): List<FolderEntity>

    @Query("SELECT * FROM folders ORDER BY created_at ASC")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE folder_id = :folderId")
    suspend fun folder(folderId: String): FolderEntity?

    @Query("UPDATE folders SET name = :name WHERE folder_id = :folderId")
    suspend fun renameFolder(folderId: String, name: String): Int

    @Query("DELETE FROM folders WHERE folder_id = :folderId")
    suspend fun deleteFolder(folderId: String): Int
}

/** One read per story: the first time it was opened and the last time. */
@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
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

    @Query(
        "SELECT EXISTS(SELECT 1 FROM read_history h " +
            "INNER JOIN articles a ON a.row_id = h.article_row WHERE a.id = :articleId)"
    )
    suspend fun isRead(articleId: String): Boolean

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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restore(history: ReadHistoryEntity)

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

    @Query(
        """
        SELECT a.* FROM articles a
        INNER JOIN read_history h ON h.article_row = a.row_id
        ORDER BY h.read_at DESC, a.row_id DESC
        """
    )
    fun historyPaging(): PagingSource<Int, StoredArticleEntity>

    @Query(
        """
        SELECT a.id AS article_id, h.first_read_at AS first_read_at,
          h.read_at AS read_at, h.scroll AS scroll
        FROM read_history h
        INNER JOIN articles a ON a.row_id = h.article_row
        ORDER BY h.read_at DESC, a.row_id DESC
        """
    )
    fun observeHistory(): Flow<List<HistoryEntry>>

    @Query(
        """
        SELECT a.id AS article_id, h.first_read_at AS first_read_at,
          h.read_at AS read_at, h.scroll AS scroll
        FROM read_history h
        INNER JOIN articles a ON a.row_id = h.article_row
        WHERE a.id = :articleId
        """
    )
    suspend fun historyEntry(articleId: String): HistoryEntry?

    @Query(
        """
        SELECT a.id AS article_id, h.first_read_at AS first_read_at,
          h.read_at AS read_at, h.scroll AS scroll
        FROM read_history h
        INNER JOIN articles a ON a.row_id = h.article_row
        ORDER BY h.read_at DESC, a.row_id DESC
        """
    )
    suspend fun allHistory(): List<HistoryEntry>

    @Query(
        """
        SELECT a.title AS title, a.language AS language FROM articles a
        INNER JOIN read_history h ON h.article_row = a.row_id
        ORDER BY h.read_at DESC, a.row_id DESC
        LIMIT 50
        """
    )
    fun observeHistoryTitles(): Flow<List<HistoryTitle>>

    @Query(
        """
        SELECT a.*, h.scroll AS scroll FROM articles a
        INNER JOIN read_history h ON h.article_row = a.row_id
        WHERE h.scroll >= :minimumProgress
          AND (:language IS NULL OR a.language = :language)
          AND (:allSources = 1 OR a.source_id IN (:sourceIds))
        ORDER BY h.read_at DESC, a.row_id DESC
        LIMIT 1
        """
    )
    fun observeResume(
        minimumProgress: Float,
        language: String?,
        sourceIds: List<String>,
        allSources: Int
    ): Flow<StoredResumeRow?>

    @Query(
        "DELETE FROM read_history WHERE article_row = " +
            "(SELECT row_id FROM articles WHERE id = :articleId)"
    )
    suspend fun deleteByArticleId(articleId: String): Int

    @Query("DELETE FROM read_history WHERE article_row = :articleRow")
    suspend fun delete(articleRow: Long): Int

    @Query("DELETE FROM read_history")
    suspend fun clear(): Int
}
