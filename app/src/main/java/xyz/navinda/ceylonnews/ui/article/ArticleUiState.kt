package xyz.navinda.ceylonnews.ui.article

import xyz.navinda.ceylonnews.data.article.ArticleFailure as ArticleFailureInfo
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.ContentBlock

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
    val failed: Boolean = false,
    val bodyLoading: Boolean = false,
    val text: String? = null,
    val failure: ArticleFailureInfo? = null,
    val checking: Boolean = false,
    val nextStory: ArticleSummary? = null
) {
    val loading: Boolean get() = article == null && !notFound && !failed
}
