package xyz.navinda.ceylonnews.data.library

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
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.SavedEntity

/** The article a long-press menu acts on, with the read state it opened with. */
data class MenuArticle(
    val id: String,
    val title: String,
    val url: String?,
    val sourceName: String,
    val isRead: Boolean
)

/** The state and actions a long-press card menu offers the shared menu UI. */
interface CardMenuController {
    /** The article the menu is open for, or null while it is closed. */
    val article: StateFlow<MenuArticle?>

    /** Whether the open article is saved, following local changes. */
    val saved: StateFlow<Boolean>

    /** Opens the menu for [article], keeping [entity] when the source supplies one. */
    fun open(article: MenuArticle, entity: ArticleEntity? = null)

    /** Closes the menu and drops any kept entity. */
    fun dismiss()

    /** Saves or unsaves the open article and reports whether it is saved now. */
    suspend fun toggleSave(): Boolean

    /** Marks the open article read or unread and reports whether it is read now. */
    suspend fun toggleRead(): Boolean
}

/**
 * The long-press menu state for the stored article store. Saved state follows
 * [StoredLibraryRepository], read state goes through its read-history methods,
 * and the last change can be undone to the exact state before it, even after
 * another menu opens. The menu is reusable by every stored-story screen.
 */
class StoredCardMenuState(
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
            current?.let { library.isSaved(it.id) } ?: flowOf(false)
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
            val before = library.saved(current.id)
            if (before != null) {
                library.unsave(current.id)
            } else {
                library.toggleSaved(current.id)
            }
            val after = library.saved(current.id)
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
            if (library.saved(action.articleId) != null) library.unsave(action.articleId)
        } else {
            library.restoreSaved(listOf(before))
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
        data class Saved(val articleId: String, val savedBefore: SavedEntity?) : Undo
        data class Read(val change: ReadUndo) : Undo
    }
}
