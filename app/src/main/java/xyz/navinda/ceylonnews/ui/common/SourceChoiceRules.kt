package xyz.navinda.ceylonnews.ui.common

import xyz.navinda.ceylonnews.data.settings.SourceChoice

/** Resolves a saved choice to what the source picker can actually show. */
object SourceChoiceRules {
    /** A recommendation without usable ids is shown as All. */
    fun effectiveChoice(
        choice: SourceChoice,
        sources: List<SourcePill>,
        recommended: Set<String>
    ): SourceChoice = when (choice) {
        SourceChoice.All -> choice

        SourceChoice.Recommended ->
            if (SourceSelectionRules.recommendedIds(recommended, sources).isEmpty()) {
                SourceChoice.All
            } else {
                choice
            }

        is SourceChoice.Only -> SourceSelectionRules.choiceFor(
            SourceSelectionRules.checkedIds(choice, sources, recommended),
            sources,
            recommended
        ) ?: SourceChoice.Recommended
    }
}
