package xyz.navinda.ceylonnews.data.catalog

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.recipe.BundleTables

/** The language word tables that travel in the bundle in use. */
class CatalogWordTables(
    val tables: Map<String, WordTable>,
    val english: WordTable?,
    /** The bot-check and ad-host tables, as the bundle stores them. */
    val browserTables: Map<String, JsonElement> = emptyMap()
) {
    /** The markers of a browser check, read once per bundle. */
    val botChecks: BotChecks by lazy { BotChecks.fromTables(browserTables) }

    companion object {
        /** No bundle tables are available yet. */
        val Empty = CatalogWordTables(emptyMap(), null)

        /** Parses the language tables in a bundle, skipping special and malformed entries. */
        fun from(raw: Map<String, JsonObject>): CatalogWordTables {
            val parsed = raw.entries
                .filterNot { (name, _) -> name in BundleTables.SPECIAL }
                .mapNotNull { (name, json) ->
                    runCatching { WordTable.fromJson(json) }.getOrNull()?.let { name to it }
                }
                .toMap()
            val english = parsed.entries
                .sortedBy { it.key }
                .firstOrNull { (_, table) -> table.language == "en" }
                ?.value
            val browser = raw.filterKeys { it in BundleTables.SPECIAL }
            return CatalogWordTables(parsed, english, browser)
        }
    }
}

/** The word tables of the bundle in use, loading the catalog if needed. */
suspend fun CatalogStore.wordTables(): CatalogWordTables = withContext(storeDispatcher) {
    storeMutex.withLock {
        currentStateLocked()
        activeTables
    }
}

/** The word tables published most recently, for pure processing on a caller's thread. */
fun CatalogStore.activeWordTables(): CatalogWordTables = activeTables
