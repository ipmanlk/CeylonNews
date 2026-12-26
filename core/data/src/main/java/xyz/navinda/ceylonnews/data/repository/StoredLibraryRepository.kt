package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.ReadHistoryEntity
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock

/** What a stored read-state change looked like before it ran, so an undo can restore it. */
data class ReadUndo(val articleId: String, val rowId: Long, val historyBefore: ReadHistoryEntity?) {
    /** Whether the story was read before the change. */
    val wasRead: Boolean get() = historyBefore != null
}

/**
 * The stored library operations the long-press menu needs: snapshots of saved rows
 * for undo, and read state through the read-history table. The row identity is looked
 * up from the stored story, so stories whose row is gone simply report no read state.
 */
class StoredLibraryRepository @Inject constructor(
    private val database: NewsDatabase,
    private val clock: Clock
) {
    /** The saved copy of one story as it is stored now, including folder and image. */
    suspend fun savedArticle(articleId: String): SavedArticleEntity? =
        database.savedArticleDao().byArticleId(articleId)

    /** Puts back a saved copy exactly as it was, keeping its folder and image fields. */
    suspend fun restoreSaved(saved: SavedArticleEntity) {
        database.savedArticleDao().save(saved)
    }

    /** Whether the stored story has a read-history entry. */
    suspend fun isRead(articleId: String): Boolean {
        val rowId = database.articleDao().rowIdById(articleId) ?: return false
        return database.readHistoryDao().byRow(rowId) != null
    }

    /**
     * Marks the story read and returns the history state it had before. Reading the
     * story again keeps its saved scroll share. A story without a stored row has no
     * history to change, so the result is null.
     */
    suspend fun markRead(articleId: String): ReadUndo? {
        val rowId = database.articleDao().rowIdById(articleId) ?: return null
        val before = database.readHistoryDao().byRow(rowId)
        database.readHistoryDao().markRead(rowId, clock.nowMillis(), null)
        return ReadUndo(articleId, rowId, before)
    }

    /**
     * Marks the story unread by dropping its history entry and returns that entry
     * before the change, including its reading position, for undo.
     */
    suspend fun markUnread(articleId: String): ReadUndo? {
        val rowId = database.articleDao().rowIdById(articleId) ?: return null
        val before = database.readHistoryDao().byRow(rowId)
        if (before != null) database.readHistoryDao().delete(rowId)
        return ReadUndo(articleId, rowId, before)
    }

    /** Restores the history row exactly as it was before the change. */
    suspend fun restoreRead(undo: ReadUndo) {
        val before = undo.historyBefore
        if (before == null) {
            database.readHistoryDao().delete(undo.rowId)
            return
        }
        val currentRow = database.articleDao().rowIdById(undo.articleId)
        if (currentRow == undo.rowId) {
            database.readHistoryDao().restore(before)
        }
    }
}
