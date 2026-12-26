package xyz.navinda.ceylonnews.data.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import xyz.navinda.ceylonnews.data.model.ArticleEntity

/** The article a long-press menu acts on, with the read state it opened with. */
data class MenuArticle(
    val id: String,
    val title: String,
    val url: String?,
    val sourceName: String,
    val isRead: Boolean
)

/** The menu target for a cached article with a known read state. */
fun ArticleEntity.toMenuArticle(isRead: Boolean) = MenuArticle(
    id = id,
    title = title,
    url = url,
    sourceName = sourceName,
    isRead = isRead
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
 * The long-press menu state shared by the feed, search and saved screens. It
 * remembers the article and an optional cached entity for saving, reports the
 * saved state, and flips save and read through the library.
 */
class CardMenuState(private val library: LibraryRepository, scope: CoroutineScope) :
    CardMenuController {
    private val target = MutableStateFlow<MenuArticle?>(null)
    private var entity: ArticleEntity? = null

    override val article: StateFlow<MenuArticle?> = target.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val saved: StateFlow<Boolean> =
        target.flatMapLatest { current ->
            current?.let { library.isSaved(it.id) } ?: flowOf(false)
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

    override fun open(article: MenuArticle, entity: ArticleEntity?) {
        this.entity = entity
        target.value = article
    }

    override fun dismiss() {
        entity = null
        target.value = null
    }

    override suspend fun toggleSave(): Boolean {
        val current = target.value ?: return false
        return if (library.isSaved(current.id).first()) {
            library.unsave(current.id)
            false
        } else {
            val cached = entity?.takeIf { it.id == current.id } ?: return false
            library.save(cached)
            true
        }
    }

    override suspend fun toggleRead(): Boolean {
        val current = target.value ?: return false
        return if (current.isRead) {
            library.forgetRead(current.id)
            target.value = current.copy(isRead = false)
            false
        } else {
            library.recordRead(current.id)
            target.value = current.copy(isRead = true)
            true
        }
    }
}
