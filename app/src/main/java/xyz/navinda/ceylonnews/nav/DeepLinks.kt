package xyz.navinda.ceylonnews.nav

import android.net.Uri
import xyz.navinda.ceylonnews.data.library.canonicalPublisherUrl

/** The intent data URI scheme shortcuts and deep links share. */
const val SHORTCUT_SCHEME = "ceylonnews"

/** Where a deep link wants to go: a tab root or one article. */
sealed interface DeepLink {
    data class Tab(val route: TopLevelRoute) : DeepLink

    data class Article(val id: String) : DeepLink

    data class ArticleUrl(val url: String) : DeepLink
}

/**
 * Reads a deep link off its data URI. Articles travel as
 * `ceylonnews://article?url=<publisher-url>`; the older
 * `ceylonnews://article/<id>` form remains supported. Anything else with the scheme resolves to its
 * tab, and anything without the scheme (or without an id) resolves to nothing
 * so the app opens as normal.
 */
fun parseDeepLink(data: Uri?): DeepLink? {
    val uri = data ?: return null
    return runCatching { parse(uri) }.getOrNull()
}

private fun parse(uri: Uri): DeepLink? {
    if (!uri.scheme.equals(SHORTCUT_SCHEME, ignoreCase = true)) return null
    return when (uri.host?.lowercase()) {
        "article" -> parseArticleLink(uri)
        "home", "new-stories" -> DeepLink.Tab(TopLevelRoute.Home)
        "search" -> DeepLink.Tab(TopLevelRoute.Search)
        "saved" -> DeepLink.Tab(TopLevelRoute.Saved)
        else -> null
    }
}

private fun parseArticleLink(uri: Uri): DeepLink? {
    val rawUrl = runCatching { uri.getQueryParameter("url") }.getOrNull()
    val secure = canonicalPublisherUrl(rawUrl)?.takeIf { it.startsWith("https://") }
    if (secure != null) return DeepLink.ArticleUrl(secure)
    val segment = runCatching { uri.pathSegments.firstOrNull() }.getOrNull()
    return segment?.takeIf { it.isNotBlank() }?.let(DeepLink::Article)
}
