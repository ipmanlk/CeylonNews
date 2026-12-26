package xyz.navinda.ceylonnews.nav

import android.net.Uri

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
    if (data?.scheme != SHORTCUT_SCHEME) return null
    if (data.host == "article") {
        data.getQueryParameter("url")?.let { rawUrl ->
            val parsed = runCatching { Uri.parse(rawUrl) }.getOrNull()
            val scheme = parsed?.scheme?.lowercase()
            if (scheme == "http" || scheme == "https") {
                val canonical = parsed.toString()
                if (canonical.isNotBlank()) return DeepLink.ArticleUrl(canonical)
            }
        }
        return data.pathSegments.firstOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let(DeepLink::Article)
    }
    return when (data.host) {
        "home", "new-stories" -> DeepLink.Tab(TopLevelRoute.Home)
        "search" -> DeepLink.Tab(TopLevelRoute.Search)
        "saved" -> DeepLink.Tab(TopLevelRoute.Saved)
        else -> null
    }
}
