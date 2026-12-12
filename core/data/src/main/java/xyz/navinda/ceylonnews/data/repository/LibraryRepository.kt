package xyz.navinda.ceylonnews.data.repository

import androidx.paging.PagingSource
import androidx.room3.withWriteTransaction
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.cache.NoopSavedImageStore
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.HistoryTitle
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * Saved articles and read history. Both are local only, and neither is ever
 * deleted by clearing the cache.
 */
@Singleton
class LibraryRepository @Inject constructor(
    private val database: CnDatabase,
    private val clock: Clock,
    private val savedImages: SavedImageStore
) {
    constructor(database: CnDatabase, clock: Clock) :
        this(database, clock, NoopSavedImageStore)

    fun isSaved(articleId: String): Flow<Boolean> = database.libraryDao().observeIsSaved(articleId)

    /** Saved rows in the reader's chosen order, optionally inside one folder. */
    fun savedPaging(sort: SavedSort, folderId: String? = null): PagingSource<Int, SavedEntity> =
        when (sort) {
            SavedSort.NewestSaved -> database.libraryDao().savedPaging(folderId)
            SavedSort.OldestSaved -> database.libraryDao().savedPagingOldest(folderId)
            SavedSort.NewestPublished -> database.libraryDao().savedPagingPublished(folderId)
        }

    /** Every saved row, optionally narrowed to one folder, for bulk actions. */
    suspend fun savedInFolder(folderId: String?): List<SavedEntity> =
        database.libraryDao().savedForFolder(folderId)

    /** Files new folders; ids come from the caller. */
    suspend fun createFolder(folder: FolderEntity) = database.libraryDao().insertFolder(folder)

    /** All folders oldest first. */
    fun observeFolders(): Flow<List<FolderEntity>> = database.libraryDao().observeFolders()

    /** Files rows into a folder, or unfiles them with null. Empty id lists do nothing. */
    suspend fun moveToFolder(ids: List<String>, folderId: String?) {
        if (ids.isEmpty()) return
        database.libraryDao().moveToFolder(ids, folderId)
    }

    /** Deletes a folder and unfiles its rows; the articles stay saved. */
    suspend fun deleteFolder(folderId: String) {
        database.withWriteTransaction {
            database.libraryDao().unfileFolder(folderId)
            database.libraryDao().deleteFolder(folderId)
        }
    }

    fun historyPaging(): PagingSource<Int, ArticleEntity> = database.libraryDao().historyPaging()

    internal fun observeHistory(): Flow<List<HistoryEntity>> =
        database.libraryDao().observeHistory()

    /** Saved titles for local suggestions, newest first. */
    fun observeSavedTitles(): Flow<List<String>> = database.libraryDao().observeSavedTitles()

    /** Read titles for local suggestions, newest read first. */
    fun observeHistoryTitles(): Flow<List<HistoryTitle>> =
        database.libraryDao().observeHistoryTitles()

    suspend fun save(article: ArticleEntity) {
        val imageUrl = article.imageUrl?.let { url ->
            try {
                savedImages.pin(article.id, url, article.imageReferer) ?: url
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                url
            }
        }
        database.libraryDao().save(
            SavedEntity(
                articleId = article.id,
                savedAt = clock.nowMillis(),
                title = article.title,
                sourceName = article.sourceName,
                imageUrl = imageUrl,
                ingestedAt = article.ingestedAt,
                imageReferer = article.imageReferer,
                publishedAt = article.publishedAt,
                timePrecision = article.timePrecision,
                timeConfidence = article.timeConfidence,
                timeSource = article.timeSource,
                timeKind = article.timeKind,
                timeStatus = article.timeStatus,
                publishedRaw = article.publishedRaw,
                publishedZone = article.publishedZone,
                updatedAt = article.updatedAt
            )
        )
    }

    suspend fun unsave(articleId: String) {
        database.libraryDao().unsave(articleId)
        savedImages.unpin(articleId)
    }

    /** Whether the article has a read-history entry. */
    suspend fun isRead(articleId: String): Boolean = database.libraryDao().isRead(articleId)

    /** Deletes the read-history entry, so the article reads as unread again. */
    suspend fun forgetRead(articleId: String) = database.libraryDao().forgetRead(articleId)

    /** Records a read without removing older history entries. */
    suspend fun recordRead(articleId: String) =
        database.libraryDao().recordRead(HistoryEntity(articleId, clock.nowMillis()))

    /** Removes one history entry; the article row and any saved copy stay. */
    suspend fun removeFromHistory(articleId: String) =
        database.libraryDao().forgetRead(articleId)

    suspend fun clearHistory() = database.libraryDao().clearHistory()

    /** Stores the scroll fraction; null marks the article finished. */
    suspend fun saveProgress(articleId: String, scroll: Float?) =
        database.libraryDao().saveProgress(articleId, scroll)

    /** The saved fraction for one article, while it is unfinished. */
    fun observeScroll(articleId: String): Flow<Float?> =
        database.libraryDao().observeScroll(articleId)

    /** The newest unfinished article for the resume card, if there is one. */
    fun observeResume(): Flow<ResumeEntry?> = database.libraryDao().observeResume()
}
