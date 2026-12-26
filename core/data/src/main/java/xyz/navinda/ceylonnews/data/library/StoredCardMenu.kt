package xyz.navinda.ceylonnews.data.library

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

/** The story a long-press menu acts on, with the read state it opened with. */
data class LibraryMenuArticle(
    val id: String,
    val title: String,
    val url: String?,
    val sourceName: String,
    val isRead: Boolean
)

/**
 * The small contract the long-press card menu needs from search and saved: the
 * open target, its live saved state, and flipping save or read.
 */
interface LibraryCardMenu {
    val article: StateFlow<LibraryMenuArticle?>
    val saved: StateFlow<Boolean>

    fun open(article: LibraryMenuArticle)

    fun dismiss()

    suspend fun toggleSave(): Boolean

    suspend fun toggleRead(): Boolean
}

/** The stored-path menu state, using the stored library and article reader. */
class StoredCardMenu(
    private val library: StoredLibraryRepository,
    scope: CoroutineScope
) : LibraryCardMenu {
    private val target = MutableStateFlow<LibraryMenuArticle?>(null)

    override val article: StateFlow<LibraryMenuArticle?> = target.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val saved: StateFlow<Boolean> =
        target.flatMapLatest { current ->
            current?.let { library.isSaved(it.id) } ?: flowOf(false)
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

    override fun open(article: LibraryMenuArticle) {
        target.value = article
    }

    override fun dismiss() {
        target.value = null
    }

    override suspend fun toggleSave(): Boolean {
        val current = target.value ?: return false
        return if (library.isSaved(current.id).first()) {
            library.unsave(current.id)
            false
        } else {
            library.toggleSaved(current.id)
            library.isSaved(current.id).first()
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
            val isRead = library.isRead(current.id)
            if (isRead) target.value = current.copy(isRead = true)
            isRead
        }
    }
}
