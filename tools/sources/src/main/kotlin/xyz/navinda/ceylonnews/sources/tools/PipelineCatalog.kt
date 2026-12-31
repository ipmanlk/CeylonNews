package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Fill
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson
import xyz.navinda.ceylonnews.ingest.recipe.Via
import xyz.navinda.ceylonnews.sources.recipe.RecipeAuthoring
import xyz.navinda.ceylonnews.sources.recipe.SharedTables
import xyz.navinda.ceylonnews.sources.recipe.WordTables

/** One authoring pipeline decoded into the recipe the app runs, with its word table. */
internal data class ToolPipeline(
    val id: String,
    val sourceId: String,
    val language: String,
    val name: String,
    val state: String,
    val reason: String?,
    val recipe: Recipe,
    val tableKey: String,
    val words: WordTable,
    val english: WordTable,
    val needsBrowser: Boolean,
    val botChecks: BotChecks = BotChecks()
)

internal class PipelineCatalog(private val sourcesDirectory: File) {
    private val authoring = RecipeAuthoring(sourcesDirectory)
    private val wordTables = WordTables(sourcesDirectory)
    private val english by lazy { wordTables.forLanguage("en") }
    private val botChecks by lazy {
        BotChecks.fromTables(
            SharedTables(sourcesDirectory).tables().associate {
                it.key to
                    it.bundled
            }
        )
    }

    fun ids(): List<String> = authoring.pipelines().map { it.id }.sorted()

    fun load(id: String, url: String? = null): ToolPipeline {
        val finished = authoring.build(id)
        val table = wordTables.forLanguage(finished.pipeline.language)
        val tableKey = table.key
        val json = if (url.isNullOrBlank()) {
            finished.recipe
        } else {
            overrideListUrl(finished.recipe, url)
        }
        val recipe = RecipeJson.format
            .decodeFromJsonElement(Recipe.serializer(), json)
            .copy(words = tableKey)
        val own = WordTable.fromJson(table.json)
        val englishTable = WordTable.fromJson(english.json)
        return ToolPipeline(
            id = finished.pipeline.id,
            sourceId = finished.pipeline.publisherId,
            language = finished.pipeline.language,
            name = finished.sourceName,
            state = finished.state,
            reason = finished.reason,
            recipe = recipe,
            tableKey = tableKey,
            words = own,
            english = englishTable,
            needsBrowser = usesBrowser(recipe),
            botChecks = botChecks
        )
    }

    fun all(): List<ToolPipeline> = ids().map(::load)

    /** The list ids `latest` reads, in recipe order. */
    fun latestListIds(recipe: Recipe): List<String> = when (val latest = recipe.latest) {
        is Listing.Own -> latest.lists?.map { it.id } ?: listOf("main")

        is Listing.SameAsHistory ->
            (recipe.history as? History.Pages)?.lists?.map { it.id } ?: listOf("main")
    }

    /** The list ids `history` reads, in recipe order. */
    fun historyListIds(recipe: Recipe): List<String> {
        val pages = recipe.history as? History.Pages ?: return emptyList()
        return pages.lists.map { it.id }
    }

    private fun overrideListUrl(recipe: JsonObject, url: String): JsonObject {
        val latest = recipe["latest"] as? JsonObject
        val partName = if (latest?.containsKey("fetch") == true) "latest" else "history"
        val part = recipe[partName] as? JsonObject
            ?: throw IllegalArgumentException("pipeline has no list request to replace")
        val fetch = part["fetch"] as? JsonObject
            ?: throw IllegalArgumentException("pipeline has no list request to replace")
        val replacement = JsonObject(fetch + ("url" to JsonPrimitive(url)))
        return JsonObject(recipe + (partName to JsonObject(part + ("fetch" to replacement))))
    }

    private fun usesBrowser(recipe: Recipe): Boolean {
        fun fetch(fetch: Fetch?): Boolean {
            if (fetch == null) return false
            if (Via.BROWSER in fetch.via) return true
            val prepare = fetch.prepare
            if (prepare != null && fetch(prepare.fetch)) return true
            return false
        }

        fun fill(steps: List<Fill>?): Boolean = steps.orEmpty().any { step ->
            step is Fill.FromListing && fetch(step.fetch)
        }

        fun article(entry: ArticleSource): Boolean = fetch(entry.fetch)

        val latest = when (val listing = recipe.latest) {
            is Listing.Own -> fetch(listing.fetch) || fill(listing.fill)
            is Listing.SameAsHistory -> false
        }
        val history = (recipe.history as? History.Pages)?.let { pages ->
            fetch(pages.fetch) || fill(pages.fill)
        } ?: false
        return latest || history || recipe.article.from.any {
            it.kind != ArticleAs.INLINE && article(it)
        }
    }
}
