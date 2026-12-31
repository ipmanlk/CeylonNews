package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.ReadHistoryEntity

/**
 * Merges two stored rows that turned out to name one story, keeping the row the caller
 * keeps. Saved and read state, article text and raw copies move to the kept row before
 * the other row disappears, so a saved story never loses its text.
 */
class StoryMerger(private val database: NewsDatabase) {
    private val articles = database.articleDao()
    private val content = database.articleContentDao()
    private val search = database.articleSearchDao()
    private val saved = database.savedArticleDao()
    private val readHistory = database.readHistoryDao()
    private val catalog = database.catalogDao()

    /**
     * Deletes [dropRowId] and moves anything only it had to [keepRowId]. Runs inside the
     * caller's write transaction when there is one. Returns false when there is nothing
     * to merge.
     */
    suspend fun merge(keepRowId: Long, dropRowId: Long): Boolean {
        if (keepRowId == dropRowId) return false
        return database.withWriteTransaction {
            val keep = articles.byRowId(keepRowId) ?: return@withWriteTransaction false
            val drop = articles.byRowId(dropRowId) ?: return@withWriteTransaction false
            val longer = moveLongerText(keepRowId, dropRowId)
            val dropText = if (longer) search.searchTextFor(dropRowId) else null
            catalog.moveKeys(dropRowId, keepRowId)
            moveSaved(keep.articleId, drop.articleId)
            moveReadState(keepRowId, dropRowId)
            if (drop.cardDirty && !keep.cardDirty) articles.markCardDirty(keepRowId)
            search.deleteRow(dropRowId)
            if (dropText != null) {
                search.deleteRow(keepRowId)
                search.insertRow(keepRowId, keep.title, keep.excerpt.orEmpty(), dropText)
            }
            articles.deleteRow(dropRowId)
            true
        }
    }

    /** Moves the dropped row's longer text and raw copy over; returns whether it was longer. */
    private suspend fun moveLongerText(keepRowId: Long, dropRowId: Long): Boolean {
        val keepBody = content.bodyFor(keepRowId)
        val dropBody = content.bodyFor(dropRowId)
        val keepLength = keepBody?.text.orEmpty().length
        val dropLength = dropBody?.text.orEmpty().length
        val longer = dropBody != null && dropLength > keepLength
        if (longer) {
            content.saveBody(dropBody.copy(articleRow = keepRowId))
        }
        val keepRaw = content.rawFor(keepRowId)
        val dropRaw = content.rawFor(dropRowId)
        if (dropRaw != null && (keepRaw == null || longer)) {
            content.saveRaw(dropRaw.copy(articleRow = keepRowId))
        }
        return longer
    }

    private suspend fun moveSaved(keepArticleId: String, dropArticleId: String) {
        val kept = saved.byArticleId(keepArticleId)
        val dropped = saved.byArticleId(dropArticleId) ?: return
        if (kept == null) {
            catalog.moveSavedArticle(dropArticleId, keepArticleId)
        } else {
            if (kept.folderId == null && dropped.folderId != null) {
                saved.moveToFolder(keepArticleId, dropped.folderId)
            }
            saved.delete(dropArticleId)
        }
    }

    private suspend fun moveReadState(keepRowId: Long, dropRowId: Long) {
        val kept = readHistory.byRow(keepRowId)
        val dropped = readHistory.byRow(dropRowId) ?: return
        val merged = if (kept == null) {
            dropped
        } else {
            ReadHistoryEntity(
                articleRow = keepRowId,
                firstReadAt = minOf(kept.firstReadAt, dropped.firstReadAt),
                readAt = maxOf(kept.readAt, dropped.readAt),
                scroll = if (dropped.readAt >= kept.readAt) dropped.scroll else kept.scroll
            )
        }
        catalog.writeReadHistory(keepRowId, merged.firstReadAt, merged.readAt, merged.scroll)
        readHistory.delete(dropRowId)
    }
}
