package xyz.navinda.ceylonnews.ui.common.feed

import xyz.navinda.ceylonnews.data.model.CardRecipe
import xyz.navinda.ceylonnews.data.model.FeedDensity

private val WHITESPACE = Regex("\\s+")

/** A card excerpt is redundant when it only repeats the headline. */
internal fun distinctExcerpt(title: String, excerpt: String?): String? {
    fun normalized(value: String): String = value
        .replace(WHITESPACE, " ")
        .trim()
        .trimEnd('.', '…')
        .lowercase()
    val candidate = excerpt?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return candidate.takeIf { normalized(it) != normalized(title) }
}

/** Which card a feed position renders under a density. */
fun cardRecipe(density: FeedDensity, index: Int): CardRecipe = when {
    density == FeedDensity.Compact -> CardRecipe.Compact
    index == 0 -> CardRecipe.Hero
    index <= 3 -> CardRecipe.Standard
    else -> CardRecipe.Compact
}
