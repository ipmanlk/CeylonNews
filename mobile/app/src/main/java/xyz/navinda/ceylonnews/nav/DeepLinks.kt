package xyz.navinda.ceylonnews.nav

import android.net.Uri

/** The intent data URI scheme shortcuts and deep links share. */
const val SHORTCUT_SCHEME = "ceylonnews"

/** Where a deep link wants to go: a tab root or one article. */
sealed interface DeepLink {
    data class Tab(val route: TopLevelRoute) : DeepLink

    data class Article(val id: String) : DeepLink
}

/**
 * Reads a deep link off its data URI. Articles travel as
 * `ceylonnews://article/<id>`; anything else with the scheme resolves to its
 * tab, and anything without the scheme (or without an id) resolves to nothing
 * so the app opens as normal.
 */
fun parseDeepLink(data: Uri?): DeepLink? {
    if (data?.scheme != SHORTCUT_SCHEME) return null
    if (data.host == "article") {
        return data.pathSegments.firstOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let(DeepLink::Article)
    }
    return when (data.host) {
        "search" -> DeepLink.Tab(TopLevelRoute.Search)
        "saved" -> DeepLink.Tab(TopLevelRoute.Saved)
        else -> null
    }
}
