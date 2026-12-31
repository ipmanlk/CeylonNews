package xyz.navinda.ceylonnews.sources.recipe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** Fills every default the recipe format gives to a finished recipe. */
internal object RecipeFinish {
    private const val ORIGIN = "format"

    fun finish(recipe: SourcedObject, origin: String): SourcedObject {
        var fields = recipe.fields
        val latest = (fields["latest"] as? SourcedObject)
            ?: throw MergeException(origin, "latest", "a recipe needs latest")
        val history = (fields["history"] as? SourcedObject)
            ?: throw MergeException(origin, "history", "a recipe needs history")

        val browser = fields["browser"]
        val browserFields = if (browser == null) {
            emptyMap()
        } else {
            (browser as? SourcedObject)?.fields
                ?: throw MergeException(origin, "browser", "browser must be an object")
        }
        fields =
            fields +
            (
                "browser" to
                    SourcedObject(
                        withDefaults(browserFields, BROWSER_DEFAULTS),
                        browser?.origin ?: ORIGIN
                    )
                )

        var latestFields = latest.fields
        latestFields = withDefaults(latestFields, mapOf("every_minutes" to JsonPrimitive(60)))
        var latestParts = fillFetches(latest.copy(fields = latestFields), "latest", origin)
        if ("fetch" in latestParts.fields) {
            latestParts = latestParts.copy(
                fields = withDefaults(
                    latestParts.fields,
                    mapOf(
                        "covers" to JsonArray(emptyList()),
                        "limit" to JsonPrimitive(50)
                    )
                )
            )
        }
        latestFields = latestParts.fields

        var historyFields = history.fields
        val historyParts = fillFetches(history, "history", origin)
        historyFields = historyParts.fields
        if ("fetch" in historyFields) {
            historyFields = withDefaults(
                historyFields,
                mapOf(
                    "time" to JsonPrimitive("exact"),
                    "order_slack_minutes" to JsonPrimitive(0),
                    "joins_home" to JsonPrimitive(true),
                    "max_age_days" to JsonPrimitive(365),
                    "recheck_days" to JsonPrimitive(3)
                )
            )
            historyFields = historyFields + (
                "pager" to pagerWithDefaults(historyFields, origin)
                )
            val parse = historyFields["parse"]
                ?: throw MergeException(origin, "history.parse", "history needs a parse")
            if (textOf(parse) == "latest") {
                for (name in listOf("links", "checks")) {
                    if (name in latestFields && name !in historyFields) {
                        historyFields = historyFields + (name to latestFields.getValue(name))
                    }
                }
            }
        }

        val article = (fields["article"] as? SourcedObject)
            ?: throw MergeException(origin, "article", "a recipe needs article")
        val from = (article.fields["from"] as? SourcedArray)
            ?: throw MergeException(origin, "article.from", "article needs a from list")
        val fromItems = from.items.mapIndexed { index, entry ->
            val source = entry as? SourcedObject
                ?: throw MergeException(
                    origin,
                    "article.from[$index]",
                    "a from entry must be an object"
                )
            if ("fetch" !in source.fields) {
                source
            } else {
                source.copy(
                    fields = source.fields + (
                        "fetch" to fetchWithDefaults(
                            source.fields.getValue("fetch"),
                            "article.from[$index].fetch",
                            origin
                        )
                        )
                )
            }
        }

        fields = fields +
            ("latest" to SourcedObject(latestFields, latest.origin)) +
            ("history" to SourcedObject(historyFields, history.origin)) +
            (
                "article" to article.copy(
                    fields = article.fields + ("from" to SourcedArray(fromItems, from.origin))
                )
                )
        return recipe.copy(fields = fields)
    }

    private fun fillFetches(part: SourcedObject, path: String, origin: String): SourcedObject {
        var fields = part.fields
        fields["fetch"]?.let { fetch ->
            fields = fields + ("fetch" to fetchWithDefaults(fetch, "$path.fetch", origin))
        }
        fields["fill"]?.let { fill ->
            val list = fill as? SourcedArray
                ?: throw MergeException(origin, "$path.fill", "fill needs a list")
            val items = list.items.mapIndexed { index, entry ->
                fillWithDefaults(entry, "$path.fill[$index]", origin)
            }
            fields = fields + ("fill" to SourcedArray(items, list.origin))
        }
        return part.copy(fields = fields)
    }

    private fun fillWithDefaults(value: Sourced, path: String, origin: String): Sourced {
        val fill = value as? SourcedObject
            ?: throw MergeException(origin, path, "a fill entry must be an object")
        var fields = fill.fields
        fields["fetch"]?.let { fetch ->
            fields = fields + ("fetch" to fetchWithDefaults(fetch, "$path.fetch", origin))
        }
        if (fields["from"]?.let(::textOf) == "page" && "max" !in fields) {
            fields = fields + ("max" to sourced(JsonPrimitive(6), ORIGIN))
        }
        return fill.copy(fields = fields)
    }

    private fun fetchWithDefaults(value: Sourced, path: String, origin: String): SourcedObject {
        val fetch = value as? SourcedObject
            ?: throw MergeException(origin, path, "fetch must be an object")
        var fields = fetch.fields
        if ("via" !in fields) {
            fields = fields + (
                "via" to sourced(JsonArray(listOf(JsonPrimitive("http"))), ORIGIN)
                )
        }
        if ("method" !in fields) {
            fields = fields + ("method" to sourced(JsonPrimitive("GET"), ORIGIN))
        }
        fields["prepare"]?.let { prepare ->
            val prepareObject = prepare as? SourcedObject
                ?: throw MergeException(origin, "$path.prepare", "prepare must be an object")
            val prepareFetch = prepareObject.fields["fetch"]
                ?: throw MergeException(origin, "$path.prepare.fetch", "prepare needs a fetch")
            fields = fields + (
                "prepare" to prepareObject.copy(
                    fields = prepareObject.fields + (
                        "fetch" to fetchWithDefaults(prepareFetch, "$path.prepare.fetch", origin)
                        )
                )
                )
        }
        return fetch.copy(fields = fields)
    }

    private fun pagerWithDefaults(history: Map<String, Sourced>, origin: String): SourcedObject {
        val value = history["pager"]
            ?: throw MergeException(origin, "history.pager", "history needs a pager")
        val pager = value as? SourcedObject
            ?: throw MergeException(origin, "history.pager", "pager must be an object")
        val by = textOf(
            pager.fields["by"]
                ?: throw MergeException(origin, "history.pager.by", "pager needs a by")
        )
            ?: throw MergeException(origin, "history.pager.by", "pager by must be text")
        val defaults = PAGER_DEFAULTS[by]
            ?: throw MergeException(origin, "history.pager.by", "unknown pager $by")
        return pager.copy(fields = withDefaults(pager.fields, defaults))
    }

    private fun withDefaults(
        fields: Map<String, Sourced>,
        defaults: Map<String, JsonElement>
    ): Map<String, Sourced> {
        var result = fields
        for ((name, value) in defaults) {
            if (name !in result) {
                result = result + (name to sourced(value, ORIGIN))
            }
        }
        return result
    }

    private val BROWSER_DEFAULTS: Map<String, JsonElement> = mapOf(
        "quiet_ms" to JsonPrimitive(1_500),
        "max_ms" to JsonPrimitive(20_000),
        "scroll" to JsonPrimitive(false),
        "images" to JsonPrimitive(false),
        "styles" to JsonPrimitive(false),
        "scripts" to JsonPrimitive(true),
        "allow_scripts" to JsonArray(emptyList()),
        "allow_xhr" to JsonArray(emptyList()),
        "dismiss" to JsonArray(emptyList()),
        "capture" to JsonPrimitive("dom")
    )

    private val PAGER_DEFAULTS: Map<String, Map<String, JsonElement>> = mapOf(
        "none" to emptyMap(),
        "time" to mapOf(
            "format" to JsonPrimitive("iso_utc"),
            "overlap_ms" to JsonPrimitive(1_000)
        ),
        "page" to mapOf("first" to JsonPrimitive(1)),
        "offset" to mapOf("first" to JsonPrimitive(0)),
        "next" to mapOf("first" to JsonPrimitive("")),
        "date" to emptyMap(),
        "segments" to emptyMap()
    )
}
