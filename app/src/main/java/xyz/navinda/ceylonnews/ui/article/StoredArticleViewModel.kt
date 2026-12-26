package xyz.navinda.ceylonnews.ui.article

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.article.ArticleHandle
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.article.ArticleState
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.ScreenPresence

/**
 * The stored article reader's view of one story. Opening another story closes
 * the previous handle and discards its state so data never crosses stories.
 */
@HiltViewModel
class StoredArticleViewModel @Inject constructor(
    private val reader: ArticleReader,
    private val settings: SettingsRepository,
    val speech: ArticleTts,
    private val appScope: CoroutineScope
) : ViewModel() {
    private data class OpenStory(
        val requestKey: String = "",
        val articleId: String? = null,
        val missing: Boolean = false,
        val failed: Boolean = false
    )

    private data class HandleView(
        val state: ArticleState? = null,
        val missing: Boolean = false,
        val failed: Boolean = false
    )

    private data class StoryExtras(
        val articleId: String? = null,
        val related: List<ArticleSummary> = emptyList(),
        val nextStory: ArticleSummary? = null
    )

    private data class SavedView(val articleId: String?, val saved: Boolean = false)

    private val open = MutableStateFlow(OpenStory())
    private val handleState = MutableStateFlow<ArticleState?>(null)
    private val extras = MutableStateFlow(StoryExtras())

    private var activeRequestKey = ""
    private var requestArticleId = ""
    private var requestArticleUrl: String? = null
    private var requestFeedId: String? = null
    private var activeArticleId: String? = null
    private var handle: ArticleHandle? = null
    private var loadJob: Job? = null
    private var generation = 0L
    private val scrollLock = Any()
    private var scrollWrites: Job? = null

    private val handleView: Flow<HandleView> = combine(open, handleState) { story, state ->
        val current = state?.takeIf {
            story.articleId != null && it.articleId == story.articleId
        }
        HandleView(state = current, missing = story.missing, failed = story.failed)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val savedView: Flow<SavedView> = open
        .map { it.articleId }
        .distinctUntilChanged()
        .flatMapLatest { articleId ->
            if (articleId == null) {
                flowOf(SavedView(null, false))
            } else {
                reader.saved(articleId).map { SavedView(articleId, it) }
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    val startScroll: Flow<Float?> = open
        .map { it.articleId }
        .distinctUntilChanged()
        .flatMapLatest { articleId ->
            if (articleId == null) flowOf(null) else reader.scroll(articleId)
        }

    val state: StateFlow<ArticleUiState> = combine(
        settings.settings,
        handleView,
        savedView,
        extras,
        open
    ) { stored, view, saved, extra, story ->
        val current = view.state
        val summary = current?.article
        val notFound = view.missing || current?.notFound == true
        val failure = current?.failure
        val failed = !notFound && (view.failed || failure != null)
        val blocks = current?.content?.blocks.orEmpty()
        val text = current?.text
        val contentLanguage = current?.textLanguage?.takeIf { it.isNotBlank() }
            ?: summary?.language?.code?.takeIf { it.isNotBlank() }
            ?: stored.language
        val article = summary?.takeUnless { notFound }?.let { item ->
            summaryToEntity(
                summary = item,
                textLanguage = current.textLanguage,
                fallbackLanguage = stored.language,
                imageReferer = current.imageReferer ?: item.imageReferer,
                fetchedAt = current.fetchedAt
            )
        }
        val matchingExtras = extra.takeIf { it.articleId == story.articleId }
        ArticleUiState(
            article = article,
            blocks = blocks,
            saved = saved.saved && saved.articleId == story.articleId,
            related = matchingExtras?.related.orEmpty(),
            fontSizeSp = stored.articleFontSize.sizeSp,
            customFont = stored.customFont,
            contentLanguage = contentLanguage,
            notFound = notFound,
            failed = failed,
            bodyLoading = current?.loading == true,
            text = text,
            failure = failure,
            checking = current?.checking == true && !notFound,
            nextStory = matchingExtras?.nextStory
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ArticleUiState())

    /** Called by the route with the navigation id and optional publisher URL and feed. */
    fun load(articleId: String, articleUrl: String? = null, feedId: String? = null) {
        val base = articleUrl?.let { "$URL_PREFIX$it" } ?: articleId
        val requestKey = feedId?.let { "$base$FEED_PREFIX$it" } ?: base
        if (requestKey.isEmpty() || requestKey == activeRequestKey) return
        startRequest(requestKey, articleId, articleUrl, feedId)
    }

    /** Forces another try for the open story, or resolves it again when it never opened. */
    fun retry() {
        val requestKey = activeRequestKey
        if (requestKey.isEmpty()) return
        val currentHandle = handle
        val articleId = activeArticleId
        if (currentHandle != null && articleId != null) {
            viewModelScope.launch {
                try {
                    currentHandle.retry()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@launch
                }
            }
            return
        }
        startRequest(requestKey, requestArticleId, requestArticleUrl, requestFeedId)
    }

    private fun startRequest(
        requestKey: String,
        articleId: String,
        articleUrl: String?,
        feedId: String?
    ) {
        activeRequestKey = requestKey
        requestArticleId = articleId
        requestArticleUrl = articleUrl
        requestFeedId = feedId
        generation += 1
        val token = generation
        closeCurrent()
        open.value = OpenStory(requestKey = requestKey)
        loadJob = viewModelScope.launch {
            val resolvedId = try {
                reader.resolveId(articleId, articleUrl)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (token == generation) {
                    open.value = OpenStory(requestKey = requestKey, failed = true)
                }
                return@launch
            }
            if (token != generation) return@launch
            if (resolvedId == null) {
                open.value = OpenStory(requestKey = requestKey, missing = true)
                return@launch
            }
            if (resolvedId.isBlank()) {
                open.value = OpenStory(requestKey = requestKey, failed = true)
                return@launch
            }
            open.value = OpenStory(requestKey = requestKey, articleId = resolvedId)
            extras.value = StoryExtras(articleId = resolvedId)
            activeArticleId = resolvedId
            launch { loadMetadata(resolvedId, token, feedId) }
            val opened = try {
                reader.open(resolvedId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (opened == null) {
                if (token == generation) {
                    activeArticleId = null
                    open.value = OpenStory(requestKey = requestKey, failed = true)
                }
                return@launch
            }
            if (token != generation) {
                opened.close()
                return@launch
            }
            handle = opened
            ScreenPresence.articleOpened()
            handleState.value = opened.state.value.takeIf { it.articleId == resolvedId }
            opened.state.collect { articleState ->
                if (token == generation && open.value.articleId == resolvedId) {
                    handleState.value = articleState
                }
            }
        }
    }

    private suspend fun loadMetadata(articleId: String, token: Long, feedId: String?) {
        val related = try {
            reader.related(articleId, feedId = feedId).filter { it.id != articleId }.take(2)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        val next = try {
            reader.nextStory(articleId, feedId)?.takeIf { it.id != articleId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (token == generation && open.value.articleId == articleId) {
            extras.value = StoryExtras(articleId = articleId, related = related, nextStory = next)
        }
    }

    /** Saves or unsaves the open story through the reader. */
    fun toggleSaved() {
        val articleId = activeArticleId ?: return
        viewModelScope.launch {
            try {
                reader.toggleSaved(articleId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
        }
    }

    /** Stores the body text size. The body reads it from settings and follows live. */
    fun setArticleFontSize(size: ArticleFontSize) {
        viewModelScope.launch {
            try {
                settings.setArticleFontSize(size)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
        }
    }

    /** Stores progress; a finished read clears it so the article reads complete. */
    fun saveScroll(articleId: String, fraction: Float?) {
        if (articleId.isEmpty() || activeArticleId != articleId) return
        val current = handleState.value
        if (current?.articleId != articleId) return
        if (current.content?.blocks.isNullOrEmpty()) return
        val write = synchronized(scrollLock) {
            val previous = scrollWrites
            appScope.launch(start = CoroutineStart.LAZY) {
                previous?.join()
                try {
                    reader.saveScroll(articleId, fraction?.coerceIn(0f, 1f))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@launch
                }
            }.also { scrollWrites = it }
        }
        write.start()
    }

    private fun closeCurrent() {
        handle?.let { open ->
            open.close()
            ScreenPresence.articleClosed()
        }
        handle = null
        loadJob?.cancel()
        loadJob = null
        handleState.value = null
        extras.value = StoryExtras()
        activeArticleId = null
    }

    override fun onCleared() {
        closeCurrent()
    }

    private companion object {
        /** Prefix for a request whose local row is found from its publisher URL. */
        const val URL_PREFIX = "url:"

        /** Separates the feed a story was opened from in the request key. */
        const val FEED_PREFIX = "|feed:"
    }
}
