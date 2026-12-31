package xyz.navinda.ceylonnews.ui.common

import xyz.navinda.ceylonnews.data.library.LibrarySource
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.SourceEntity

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

    /** Catalog publishers that carry the content language, in name order. */
    fun publishersFor(all: List<LibrarySource>, language: Language): List<SourcePill> =
        all.filter { source -> language.code in source.languages }
            .sortedBy { it.name.lowercase() }
            .map { SourcePill(it.id, it.name) }

    /** Shows every source when no source list is configured. */
    fun visibleSources(sources: List<SourcePill>, configured: Set<String>?): List<SourcePill> =
        configured?.let { ids -> sources.filter { it.id in ids } } ?: sources

    /** Applies a temporary Home filter within the sources enabled for the language. */
    fun effectiveFeedSources(
        configured: Set<String>?,
        activeFilter: Set<String>?
    ): Set<String>? {
        if (activeFilter.isNullOrEmpty()) return configured
        if (configured == null) return activeFilter
        return activeFilter.intersect(configured).ifEmpty { configured }
    }

    /** Drops saved ids that no longer exist, and treats an empty result as All. */
    fun prune(selected: Set<String>, available: List<SourcePill>): Set<String> {
        if (available.isEmpty()) return selected
        val valid = available.mapTo(mutableSetOf()) { it.id }
        return selected.filterTo(mutableSetOf()) { it in valid }
    }

    /** A selection with no ids means All, never "no sources selected". */
    fun normalize(selected: Set<String>?): Set<String>? = selected?.takeIf { it.isNotEmpty() }

    /**
     * Applies one pill tap. With no filter active the tapped source becomes the
     * whole selection, so the first tap narrows the feed instead of selecting
     * every other source. Choosing the last missing source, or deselecting the
     * last chosen source, returns to All.
     */
    fun toggle(selected: Set<String>?, available: List<SourcePill>, id: String): Set<String>? {
        val next = when {
            selected == null -> setOf(id)
            id in selected -> selected - id
            else -> selected + id
        }
        val all = available.mapTo(mutableSetOf()) { it.id }
        return if (next.isEmpty() || (all.isNotEmpty() && next.containsAll(all))) null else next
    }

    private fun covers(source: SourceEntity, language: Language): Boolean =
        source.languages.split(',').any { it.trim() == language.code }
}
