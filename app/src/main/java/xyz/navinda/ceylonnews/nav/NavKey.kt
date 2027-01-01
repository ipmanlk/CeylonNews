package xyz.navinda.ceylonnews.nav

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The four tabs. Each owns a back stack. */
@Serializable
data object Home : NavKey

@Serializable
data object Search : NavKey

@Serializable
data object Saved : NavKey

@Serializable
data object Settings : NavKey

/** Reached from Settings only; it has no tab of its own. */
@Serializable
data object ReadHistory : NavKey

@Serializable
data object Licenses : NavKey

@Serializable
data object Troubleshooting : NavKey

/** An article opened on the active tab's stack, with its feed when opened from one. */
@Serializable
data class Article(val id: String, val url: String? = null, val feedId: String? = null) : NavKey

/**
 * One source's articles, opened from a card's source badge or a search result.
 * The language is the one the reader was browsing when the source was opened.
 */
@Serializable
data class SourceFeed(val sourceId: String, val sourceName: String, val language: String? = null) :
    NavKey
