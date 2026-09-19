package xyz.navinda.ceylonnews.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.repository.LibraryRepository

/** The read history, newest first, with per-item remove and a clear-all action. */
@HiltViewModel
class HistoryViewModel @Inject constructor(private val libraryRepository: LibraryRepository) :
    ViewModel() {
    val history: Flow<PagingData<ArticleEntity>> = Pager(
        PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = false)
    ) {
        libraryRepository.historyPaging()
    }.flow.cachedIn(viewModelScope)

    /** Removes one entry; the article row and any saved copy stay. */
    fun removeEntry(articleId: String) {
        viewModelScope.launch { libraryRepository.removeFromHistory(articleId) }
    }

    fun clearHistory() {
        viewModelScope.launch { libraryRepository.clearHistory() }
    }

    private companion object {
        const val PAGE_SIZE = 30
    }
}
