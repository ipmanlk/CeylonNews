package xyz.navinda.ceylonnews.data.catalog

import xyz.navinda.ceylonnews.data.store.ArticleKeyEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase

/**
 * Rewrites stored keys one for one. Two rows that end up sharing a key are merged, keeping
 * the older row and moving its saved text, read place and folder, so a moved key never
 * reaches two stories. Keys and owners are read and written in batches.
 */
internal class StoredKeyMover(private val database: NewsDatabase) {
    private val articles = database.articleDao()
    private val catalog = database.catalogDao()
    private val merger = StoryMerger(database)

    suspend fun move(rewrites: List<Pair<String, String>>) {
        if (rewrites.isEmpty()) return
        val sources = rewrites.map { it.first }.distinct()
        val owners = mutableMapOf<String, Long>()
        for (chunk in (sources + rewrites.map { it.second }).distinct().chunked(KEY_BATCH)) {
            catalog.keyOwners(chunk).forEach { owners.putIfAbsent(it.key, it.articleRow) }
        }
        val dropped = mutableMapOf<Long, Long>()
        fun ownerOf(key: String): Long? = owners[key]?.let { resolve(it, dropped) }
        val byTarget = rewrites.groupBy({ it.second }, { it.first })
        for ((target, fromKeys) in byTarget) {
            val candidates = (fromKeys.mapNotNull(::ownerOf) + listOfNotNull(ownerOf(target)))
                .toSet()
            val keep = oldestOf(candidates) ?: continue
            for (drop in candidates) {
                if (drop != keep) {
                    merger.merge(keep, drop)
                    dropped[drop] = keep
                }
            }
            owners[target] = keep
        }
        for (chunk in sources.chunked(KEY_BATCH)) {
            catalog.deleteKeys(chunk)
        }
        val puts = byTarget.keys.mapNotNull { target ->
            ownerOf(target)?.let { ArticleKeyEntity(target, it) }
        }
        for (chunk in puts.chunked(KEY_BATCH)) {
            catalog.putKeys(chunk)
        }
    }

    /** Follows a row that was merged into another while keys are rewritten. */
    private fun resolve(row: Long, dropped: Map<Long, Long>): Long {
        var current = row
        var steps = 0
        while (steps < MAX_MERGE_STEPS) {
            current = dropped[current] ?: return current
            steps++
        }
        return current
    }

    /** The oldest of the rows now sharing a key; later rows lose and are merged away. */
    private suspend fun oldestOf(rows: Set<Long>): Long? {
        if (rows.isEmpty()) return null
        if (rows.size == 1) return rows.first()
        var keep: Long? = null
        var seen = 0L
        for (row in rows) {
            val article = articles.byRowId(row) ?: continue
            val current = keep
            if (current == null || article.firstSeenAt < seen ||
                (article.firstSeenAt == seen && row < current)
            ) {
                keep = row
                seen = article.firstSeenAt
            }
        }
        return keep
    }

    private companion object {
        const val KEY_BATCH = 500
        const val MAX_MERGE_STEPS = 16
    }
}
