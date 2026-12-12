package xyz.navinda.ceylonnews.ui.home

import androidx.paging.PagingData
import androidx.paging.cachedIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.repository.FeedRepository

/** The home pager for the current language, source selection and read filter. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun homeFeedFlow(
    language: Flow<Language>,
    selected: Flow<Set<String>?>,
    hideRead: Flow<Boolean>,
    repository: FeedRepository,
    scope: CoroutineScope
): Flow<PagingData<FeedItem>> =
    combine(language, selected, hideRead) { lang, chosen, hidden ->
        Triple(lang, chosen, hidden)
    }
        .distinctUntilChanged()
        .flatMapLatest { (lang, chosen, hidden) ->
            repository.pagingData(lang, chosen, hidden)
        }
        .cachedIn(scope)

/** True only while Hide read is on and the selection has read stories to show. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun homeHasReadStories(
    hideRead: Flow<Boolean>,
    language: Flow<Language>,
    selected: Flow<Set<String>?>,
    repository: FeedRepository
): Flow<Boolean> = hideRead.flatMapLatest { hidden ->
    if (!hidden) {
        flowOf(false)
    } else {
        combine(language, selected) { lang, chosen -> lang to chosen }
            .flatMapLatest { (lang, chosen) -> repository.hasReadStories(lang, chosen) }
    }
}.distinctUntilChanged()
