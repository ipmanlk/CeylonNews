package xyz.navinda.ceylonnews.ui.article

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.paging.Freshness
import xyz.navinda.ceylonnews.data.repository.ArticleRepository
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock

/** The article the reader is looking at, its body, its saved state and its related list. */
data class ArticleUiState(
    val article: ArticleEntity? = null,
    val blocks: List<ContentBlock> = emptyList(),
    val saved: Boolean = false,
    val related: List<ArticleSummary> = emptyList(),
    val fontSizeSp: Int = 17,
    val customFont: Boolean = false,
    val contentLanguage: String? = null,
    val notFound: Boolean = false,
    val failed: Boolean = false
) {
    val loading: Boolean get() = article == null && !notFound && !failed
}

private data class ArticleMeta(
    val fontSizeSp: Int,
    val customFont: Boolean,
    val contentLanguage: String?,
    val failure: ArticleFailure?
)

private enum class ArticleFailure {
    NotFound,
    Retryable
}

/**
 * The article detail. It reads the cached row and body immediately, refreshes
 * when the cache is older than an hour, records the read and fetches the related
 * list once.
 */
@HiltViewModel
class ArticleViewModel @Inject constructor(
    private val articleRepository: ArticleRepository,
    private val libraryRepository: LibraryRepository,
    private val settings: SettingsRepository,
    private val clock: Clock,
    val speech: ArticleTts
) : ViewModel() {
    private val id = MutableStateFlow("")
    private val related = MutableStateFlow<List<ArticleSummary>>(emptyList())
    private val error = MutableStateFlow<ArticleFailure?>(null)

    private val meta = combine(settings.settings, error) { stored, failure ->
        ArticleMeta(
            fontSizeSp = stored.articleFontSize.sizeSp,
            customFont = stored.customFont,
            contentLanguage = stored.language,
            failure = failure
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<ArticleUiState> = combine(
        id.flatMapLatest { articleRepository.summary(it) },
        id.flatMapLatest { articleRepository.content(it) },
        id.flatMapLatest { libraryRepository.isSaved(it) },
        related,
        meta
    ) { article, content, saved, relatedItems, metaState ->
        ArticleUiState(
            article = article,
            blocks = content?.blocks.orEmpty(),
            saved = saved,
            related = relatedItems,
            fontSizeSp = metaState.fontSizeSp,
            customFont = metaState.customFont,
            contentLanguage = metaState.contentLanguage,
            notFound = metaState.failure == ArticleFailure.NotFound,
            failed = metaState.failure == ArticleFailure.Retryable
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ArticleUiState())

    /** Called once by the route with the id from the navigation key. */
    fun load(articleId: String, articleUrl: String? = null) {
        val requestKey = articleUrl?.let { "url:$it" } ?: articleId
        if (id.value == requestKey) return
        id.value = requestKey
        startLoad(requestKey, articleUrl)
    }

    /** Re-runs the fetch for the current article after a failure. */
    fun retry() {
        val articleId = id.value
        if (articleId.isEmpty()) return
        startLoad(articleId)
    }

    private fun startLoad(articleId: String, articleUrl: String? = null) {
        error.value = null
        viewModelScope.launch {
            val resolvedId = articleUrl?.let { articleRepository.idForUrl(it) }
                ?: articleId.takeUnless { it.startsWith("url:") }
            if (resolvedId == null || resolvedId.isBlank()) {
                error.value = ArticleFailure.NotFound
                related.value = emptyList()
                return@launch
            }
            if (id.value != resolvedId) id.value = resolvedId
            val cached = articleRepository.summary(resolvedId).first()
            if (cached == null) {
                error.value = ArticleFailure.NotFound
                related.value = emptyList()
                return@launch
            }
            val now = clock.nowMillis()
            val bodyStale = cached.contentFetchedAt == null ||
                Freshness.isStale(cached.contentFetchedAt, now, Freshness.ARTICLE_MILLIS)
            if (bodyStale) {
                val hadContent = articleRepository.content(resolvedId).first() != null
                articleRepository.refresh(resolvedId).onFailure {
                    if (!hadContent) error.value = ArticleFailure.Retryable
                }
            }
            libraryRepository.recordRead(resolvedId)
            fetchRelated(resolvedId)
        }
    }

    private suspend fun fetchRelated(articleId: String) {
        val language = Language.fromCode(settings.current().language)
            .takeIf { it != Language.Unknown }
        articleRepository.related(articleId, language).onSuccess { items ->
            related.value = items.filter { it.id != articleId }.take(2)
        }
    }

    /** Saves or unsaves the article using the cached snapshot. */
    fun toggleSaved() {
        val articleId = id.value
        if (articleId.isEmpty()) return
        viewModelScope.launch {
            val article = articleRepository.summary(articleId).first() ?: return@launch
            if (libraryRepository.isSaved(articleId).first()) {
                libraryRepository.unsave(articleId)
            } else {
                libraryRepository.save(article)
            }
        }
    }

    /** Stores the body text size. The body reads it from settings and follows live. */
    fun setArticleFontSize(size: ArticleFontSize) {
        viewModelScope.launch {
            settings.setArticleFontSize(size)
        }
    }

    /**
     * The saved scroll fraction for the open article, while it is unfinished.
     * Completing the article clears it, which also dismisses the resume card.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val startScroll: Flow<Float?> = id.flatMapLatest { articleId ->
        if (articleId.isEmpty()) flowOf(null) else libraryRepository.observeScroll(articleId)
    }

    /** Stores progress; a finished read clears it so the article reads complete. */
    fun saveScroll(articleId: String, fraction: Float?) {
        if (articleId.isEmpty()) return
        viewModelScope.launch {
            libraryRepository.saveProgress(articleId, fraction)
        }
    }
}
