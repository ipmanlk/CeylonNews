package xyz.navinda.ceylonnews.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.library.HistoryEntry
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.model.ArticleEntity

/** What the history undo bar is offering to bring back. */
enum class HistoryUndoKind {
    MarkedUnread,
    RemovedEntry,
    Cleared
}

/**
 * The read history over the stored library, newest first, with per-item remove,
 * mark unread, clear-all and one shared undo window.
 */
@HiltViewModel
class StoredHistoryViewModel @Inject constructor(
    private val libraryRepository: StoredLibraryRepository
) : ViewModel() {
    private val pendingUndoState = MutableStateFlow<HistoryUndoKind?>(null)
    private var pendingEntries = emptyList<HistoryEntry>()
    private var undoJob: Job? = null

    /** The undo action available after the latest history change, if any. */
    val pendingUndo: StateFlow<HistoryUndoKind?> = pendingUndoState.asStateFlow()

    val history: Flow<PagingData<ArticleEntity>> = Pager(
        PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = false)
    ) {
        libraryRepository.historyPaging()
    }.flow.cachedIn(viewModelScope)

    /** Removes one entry; the article row and any saved copy stay. */
    fun removeEntry(articleId: String) {
        viewModelScope.launch {
            val entry = libraryRepository.removeFromHistory(articleId)
            if (entry == null) {
                clearPendingUndo()
            } else {
                offerUndo(HistoryUndoKind.RemovedEntry, listOf(entry))
            }
        }
    }

    /** Marks one story unread by removing its history entry, keeping an undo. */
    fun markUnread(articleId: String) {
        viewModelScope.launch {
            val entry = libraryRepository.forgetRead(articleId)
            if (entry == null) {
                clearPendingUndo()
            } else {
                offerUndo(HistoryUndoKind.MarkedUnread, listOf(entry))
            }
        }
    }

    /** Clears the history list, returning the removed entries for undo. */
    fun clearHistory() {
        viewModelScope.launch {
            val entries = libraryRepository.clearHistory()
            if (entries.isEmpty()) {
                clearPendingUndo()
            } else {
                offerUndo(HistoryUndoKind.Cleared, entries)
            }
        }
    }

    /** Restores the last history change, skipping stories that were deleted since. */
    fun undo() {
        val entries = pendingEntries
        clearPendingUndo()
        if (entries.isEmpty()) return
        viewModelScope.launch {
            try {
                libraryRepository.restoreHistory(entries)
            } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The entries stay removed when the store cannot restore them.
            }
        }
    }

    private fun offerUndo(kind: HistoryUndoKind, entries: List<HistoryEntry>) {
        undoJob?.cancel()
        pendingEntries = entries
        pendingUndoState.value = kind
        undoJob = viewModelScope.launch {
            delay(HISTORY_UNDO_MILLIS)
            if (pendingUndoState.value == kind) {
                pendingEntries = emptyList()
                pendingUndoState.value = null
            }
        }
    }

    private fun clearPendingUndo() {
        undoJob?.cancel()
        undoJob = null
        pendingEntries = emptyList()
        pendingUndoState.value = null
    }

    internal companion object {
        const val PAGE_SIZE = 30
        const val HISTORY_UNDO_MILLIS = 5_000L
    }
}
