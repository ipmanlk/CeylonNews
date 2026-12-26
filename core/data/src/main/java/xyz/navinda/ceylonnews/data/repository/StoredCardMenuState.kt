package xyz.navinda.ceylonnews.data.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity

/**
 * The long-press menu state for the stored article store. Saved state follows
 * [ArticleReader], read state goes through [StoredLibraryRepository], and the
 * last change can be undone to the exact state before it, even after another
 * menu opens. The menu is reusable by every stored-story screen.
 */
class StoredCardMenuState(
    private val reader: ArticleReader,
    private val library: StoredLibraryRepository,
    scope: CoroutineScope
) : CardMenuController {
    private val target = MutableStateFlow<MenuArticle?>(null)
    private val actions = Mutex()
    private var undoable: Undo? = null

    override val article: StateFlow<MenuArticle?> = target.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val saved: StateFlow<Boolean> =
        target.flatMapLatest { current ->
            current?.let { reader.saved(it.id) } ?: flowOf(false)
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

    /** Opens the menu for [article]; the stored store saves from its own row. */
    override fun open(article: MenuArticle, entity: ArticleEntity?) {
        target.value = article
    }

    /** Closes the menu without dropping the undo of the last completed change. */
    override fun dismiss() {
        target.value = null
    }

    override suspend fun toggleSave(): Boolean {
        val current = target.value ?: return false
        return actions.withLock {
            val before = library.savedArticle(current.id)
            reader.toggleSaved(current.id)
            val after = library.savedArticle(current.id)
            if ((before != null) == (after != null)) return@withLock before != null
            undoable = Undo.Saved(current.id, before)
            after != null
        }
    }

    override suspend fun toggleRead(): Boolean {
        val current = target.value ?: return false
        return actions.withLock {
            if (library.isRead(current.id)) {
                val change = library.markUnread(current.id) ?: return@withLock false
                undoable = Undo.Read(change)
                updateRead(current.id, false)
                false
            } else {
                val change = library.markRead(current.id) ?: return@withLock false
                undoable = Undo.Read(change)
                updateRead(current.id, true)
                true
            }
        }
    }

    /**
     * Undoes the last save, unsave, read or unread change exactly as it was before,
     * whichever article's menu happens to be open now.
     */
    suspend fun undo(): Boolean = actions.withLock {
        val action = undoable ?: return@withLock false
        undoable = null
        when (action) {
            is Undo.Saved -> undoSaved(action)
            is Undo.Read -> undoRead(action)
        }
        true
    }

    private suspend fun undoSaved(action: Undo.Saved) {
        val before = action.savedBefore
        if (before == null) {
            val current = library.savedArticle(action.articleId)
            if (current != null) reader.toggleSaved(action.articleId)
        } else {
            library.restoreSaved(before)
        }
    }

    private suspend fun undoRead(action: Undo.Read) {
        library.restoreRead(action.change)
        updateRead(action.change.articleId, action.change.wasRead)
    }

    private fun updateRead(articleId: String, isRead: Boolean) {
        val current = target.value
        if (current?.id == articleId) {
            target.value = current.copy(isRead = isRead)
        }
    }

    private sealed interface Undo {
        data class Saved(val articleId: String, val savedBefore: SavedArticleEntity?) : Undo
        data class Read(val change: ReadUndo) : Undo
    }
}
