package xyz.navinda.ceylonnews.ui.home

import xyz.navinda.ceylonnews.data.db.entity.SourceEntity
import xyz.navinda.ceylonnews.data.model.Language

/** One source as the filter row shows it. */
data class SourcePill(val id: String, val name: String)

/**
 * The rules that turn the cached source list into the filter row. They are pure
 * so the per-language pruning can be checked without a database.
 */
object HomeFilters {
    /** Sources that carry the current content language, in name order. */
    fun sourcesFor(all: List<SourceEntity>, language: Language): List<SourcePill> =
        all.filter { source -> covers(source, language) }
            .map { SourcePill(it.id, it.name) }

    /** Drops saved ids that no longer exist for the language. */
    fun prune(selected: Set<String>, available: List<SourcePill>): Set<String> {
        if (available.isEmpty()) return selected
        val valid = available.mapTo(mutableSetOf()) { it.id }
        return selected.filterTo(mutableSetOf()) { it in valid }
    }

    private fun covers(source: SourceEntity, language: Language): Boolean =
        source.languages.split(',').any { it.trim() == language.code }
}
