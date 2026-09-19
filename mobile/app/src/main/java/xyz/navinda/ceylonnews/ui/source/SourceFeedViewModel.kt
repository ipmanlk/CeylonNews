package xyz.navinda.ceylonnews.ui.source

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.repository.CardMenuState
import xyz.navinda.ceylonnews.data.repository.FeedRepository
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.repository.toMenuArticle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository

/**
 * One source's articles. It reuses the home feed's pager with a single source
 * id, following the stored language, so no API change is needed.
 */
@HiltViewModel
class SourceFeedViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val sourceRepository: SourceRepository,
    private val settings: SettingsRepository,
    libraryRepository: LibraryRepository
) : ViewModel() {
    private val sourceId = MutableStateFlow("")
    private val language = MutableStateFlow(Language.En)

    /** The long-press menu, shared with the feed and search. */
    val menu = CardMenuState(libraryRepository, viewModelScope)

    @OptIn(ExperimentalCoroutinesApi::class)
    val feed: Flow<PagingData<FeedItem>> =
        combine(language, sourceId) { lang, id -> lang to id }
            .distinctUntilChanged()
            .flatMapLatest { (lang, id) ->
                if (id.isBlank()) {
                    flowOf(PagingData.empty())
                } else {
                    feedRepository.pagingData(lang, setOf(id), hideRead = false)
                }
            }
            .cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            settings.settings.collect { stored ->
                val storedLanguage = Language.fromCode(stored.language)
                    .takeIf { it != Language.Unknown }
                    ?: Language.En
                if (language.value != storedLanguage) {
                    language.value = storedLanguage
                    sourceRepository.refresh(storedLanguage)
                }
            }
        }
    }

    /** Points the pager at one source. */
    fun openSource(id: String) {
        sourceId.value = id
    }

    /** Opens the long-press menu for one row. */
    fun openMenu(item: FeedItem) {
        menu.open(item.article.toMenuArticle(item.isRead), item.article)
    }
}
