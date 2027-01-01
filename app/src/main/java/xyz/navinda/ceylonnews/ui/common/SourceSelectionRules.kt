package xyz.navinda.ceylonnews.ui.common

import xyz.navinda.ceylonnews.data.settings.SourceChoice

/** The source dialog's selection rules, kept pure so they are checked without a screen. */
object SourceSelectionRules {
    /** Every publisher the dialog can show. */
    fun availableIds(sources: List<SourcePill>): Set<String> =
        sources.mapTo(mutableSetOf()) { it.id }

    /** The recommended ids that exist in the current source list. */
    fun recommendedIds(
        recommended: Set<String>,
        sources: List<SourcePill>
    ): Set<String> = recommended.intersect(availableIds(sources))

    /** The boxes that show as checked for one choice. */
    fun checkedIds(
        choice: SourceChoice,
        sources: List<SourcePill>,
        recommended: Set<String>
    ): Set<String> = when (choice) {
        SourceChoice.Recommended -> recommendedIds(recommended, sources)
        SourceChoice.All -> availableIds(sources)
        is SourceChoice.Only -> choice.ids.intersect(availableIds(sources))
    }

    /** One checkbox tap adds or removes that publisher from what is already checked. */
    fun toggle(checked: Set<String>, id: String): Set<String> =
        if (id in checked) checked - id else checked + id

    /**
     * The saved choice for the checked set. Empty has no choice yet, a set equal to the
     * recommended ids becomes Recommended, equal to every source becomes All, and anything
     * else is a custom list.
     */
    fun choiceFor(
        checked: Set<String>,
        sources: List<SourcePill>,
        recommended: Set<String>
    ): SourceChoice? {
        val available = availableIds(sources)
        val effective = checked.intersect(available)
        if (effective.isEmpty()) return null
        val recommendedAvailable = recommendedIds(recommended, sources)
        return when {
            effective == recommendedAvailable -> SourceChoice.Recommended
            effective == available -> SourceChoice.All
            else -> SourceChoice.Only(effective)
        }
    }
}
