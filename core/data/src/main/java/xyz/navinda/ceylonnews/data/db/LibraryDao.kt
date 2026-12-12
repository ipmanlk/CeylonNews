package xyz.navinda.ceylonnews.data.db

import androidx.paging.PagingSource
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.model.SavedEntity

/** Saved articles and read history. Both are local only and survive a cache clear. */
@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
interface LibraryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(article: SavedEntity)

    @Query("DELETE FROM saved_articles WHERE article_id = :articleId")
    suspend fun unsave(articleId: String)

    @Query("DELETE FROM saved_articles WHERE article_id IN (:articleIds)")
    suspend fun unsaveAll(articleIds: List<String>)

    @Query("UPDATE saved_articles SET image_url = :imageUrl WHERE article_id = :articleId")
    suspend fun updateSavedImage(articleId: String, imageUrl: String)

    @Query("SELECT EXISTS(SELECT 1 FROM saved_articles WHERE article_id = :articleId)")
    fun observeIsSaved(articleId: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM read_history WHERE article_id = :articleId)")
    suspend fun isRead(articleId: String): Boolean

    @Query("DELETE FROM read_history WHERE article_id = :articleId")
    suspend fun forgetRead(articleId: String)

    @Query(
        "SELECT * FROM saved_articles WHERE (:folderId IS NULL OR folder_id = :folderId) ORDER BY saved_at DESC"
    )
    fun savedPaging(folderId: String?): PagingSource<Int, SavedEntity>

    @Query(
        "SELECT * FROM saved_articles WHERE (:folderId IS NULL OR folder_id = :folderId) ORDER BY saved_at ASC"
    )
    fun savedPagingOldest(folderId: String?): PagingSource<Int, SavedEntity>

    @Query(
        "SELECT * FROM saved_articles WHERE (:folderId IS NULL OR folder_id = :folderId) " +
            "ORDER BY COALESCE(published_at, ingested_at) DESC, saved_at DESC"
    )
    fun savedPagingPublished(folderId: String?): PagingSource<Int, SavedEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFolder(folder: FolderEntity)

    @Query("SELECT * FROM folders ORDER BY created_at ASC")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Query("UPDATE saved_articles SET folder_id = :folderId WHERE article_id IN (:ids)")
    suspend fun moveToFolder(ids: List<String>, folderId: String?)

    @Query("UPDATE saved_articles SET folder_id = NULL WHERE folder_id = :folderId")
    suspend fun unfileFolder(folderId: String)

    @Query("DELETE FROM folders WHERE folder_id = :folderId")
    suspend fun deleteFolder(folderId: String)

    @Query("SELECT * FROM saved_articles WHERE article_id = :articleId")
    suspend fun saved(articleId: String): SavedEntity?

    @Query("SELECT * FROM saved_articles WHERE (:folderId IS NULL OR folder_id = :folderId)")
    suspend fun savedForFolder(folderId: String?): List<SavedEntity>

    @Query("SELECT article_id FROM saved_articles")
    suspend fun savedArticleIds(): List<String>

    @Query("SELECT title FROM saved_articles ORDER BY saved_at DESC LIMIT 50")
    fun observeSavedTitles(): Flow<List<String>>

    @Query(
        """
        SELECT a.title AS title, a.language AS language FROM articles a
        INNER JOIN read_history h ON h.article_id = a.id
        ORDER BY h.read_at DESC, h.rowid DESC
        LIMIT 50
        """
    )
    fun observeHistoryTitles(): Flow<List<HistoryTitle>>

    /**
     * Records an open without discarding progress the article already has.
     * A new row starts unfinished; an existing row only moves to the top of
     * history, so reopening a story does not send the reader back to the top.
     */
    @Transaction
    suspend fun recordRead(history: HistoryEntity) {
        if (insertRead(history) == -1L) updateReadAt(history.articleId, history.readAt)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRead(history: HistoryEntity): Long

    @Query("UPDATE read_history SET read_at = :readAt WHERE article_id = :articleId")
    suspend fun updateReadAt(articleId: String, readAt: Long)

    /**
     * The history as cards, newest read first. It joins the cached article so a
     * card can show the title and source; the prune guards keep the joined row
     * alive while the history entry exists.
     */
    @Query(
        """
        SELECT a.* FROM articles a
        INNER JOIN read_history h ON h.article_id = a.id
        ORDER BY h.read_at DESC, h.rowid DESC
        """
    )
    fun historyPaging(): PagingSource<Int, ArticleEntity>

    @Query("SELECT * FROM read_history ORDER BY read_at DESC, rowid DESC")
    fun observeHistory(): Flow<List<HistoryEntity>>

    /** Stores the scroll fraction without touching the read order or timestamp. */
    @Query("UPDATE read_history SET scroll = :scroll WHERE article_id = :articleId")
    suspend fun saveProgress(articleId: String, scroll: Float?)

    /** The saved fraction for one article, if it is still unfinished. */
    @Query("SELECT scroll FROM read_history WHERE article_id = :articleId")
    fun observeScroll(articleId: String): Flow<Float?>

    /**
     * The resume pick: the newest article with meaningful unfinished progress
     * in the reader's language and source selection, with its cached row so the
     * card shows the title without another query. The articles table still pins
     * history rows, so the join always hits.
     */
    @Query(
        """
        SELECT a.*, h.scroll AS scroll FROM articles a
        INNER JOIN read_history h ON h.article_id = a.id
        WHERE h.scroll >= :minimumProgress
          AND (:language IS NULL OR a.language = :language)
          AND (:allSources = 1 OR a.source_id IN (:sourceIds))
        ORDER BY h.read_at DESC, h.rowid DESC
        LIMIT 1
        """
    )
    fun observeResume(
        minimumProgress: Float,
        language: String?,
        sourceIds: List<String>,
        allSources: Int
    ): Flow<ResumeEntry?>

    /** The unfiltered pick, used where no reader settings are available. */
    @Query(
        """
        SELECT a.*, h.scroll AS scroll FROM articles a
        INNER JOIN read_history h ON h.article_id = a.id
        WHERE h.scroll IS NOT NULL
        ORDER BY h.read_at DESC, h.rowid DESC
        LIMIT 1
        """
    )
    fun observeResume(): Flow<ResumeEntry?>

    @Query("DELETE FROM read_history")
    suspend fun clearHistory()
}
