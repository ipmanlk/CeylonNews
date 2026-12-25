package xyz.navinda.ceylonnews.sources.recipe

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal open class AuthoringException(message: String) : IllegalArgumentException(message)

/** One pipeline named by its publisher and language. */
internal data class PipelineRef(val publisherId: String, val language: String) {
    val id: String = "$publisherId/$language"
}

/** A finished recipe and the authoring file every final value came from. */
internal data class FinishedRecipe(
    val pipeline: PipelineRef,
    val recipe: JsonObject,
    val origins: Map<String, String>
)

/**
 * Reads the layered authoring files and merges one pipeline in the format's order:
 * defaults, templates, publisher, pipeline.
 */
internal class RecipeAuthoring(private val sourcesDirectory: File) {
    private val sharedDirectory = sourcesDirectory.resolve("shared")
    private val publishersDirectory = sourcesDirectory.resolve("publishers")
    private val publishers: List<Publisher> by lazy(::readPublishers)

    fun pipelines(): List<PipelineRef> = publishers.flatMap { publisher ->
        val entries = publisher.document.fields["pipelines"] as? SourcedObject
            ?: throw MergeException(publisher.origin, "pipelines", "missing pipelines")
        entries.fields.map { (language, value) ->
            if (value !is SourcedObject) {
                throw MergeException(
                    publisher.origin,
                    "pipelines.$language",
                    "a pipeline must be an object"
                )
            }
            PipelineRef(publisher.id, language)
        }
    }

    fun build(pipeline: String): FinishedRecipe {
        val parts = pipeline.split('/')
        if (parts.size != 2 || parts.any(String::isEmpty)) {
            throw AuthoringException("Pipeline id must be publisher/language, not $pipeline")
        }
        return build(parts[0], parts[1])
    }

    fun build(publisherId: String, language: String): FinishedRecipe {
        val publisher = publishers.firstOrNull { it.id == publisherId }
            ?: throw AuthoringException("publisher not found: $publisherId")
        val pipelines = publisher.document.fields["pipelines"] as? SourcedObject
            ?: throw MergeException(publisher.origin, "pipelines", "missing pipelines")
        val pipeline = pipelines.fields[language] as? SourcedObject
            ?: throw MergeException(publisher.origin, "pipelines.$language", "missing pipeline")
        val pipelineOrigin = "${publisher.origin} pipelines/$language"

        val templates = templateLayers(publisher, pipeline, language)
        val defaults = loadSourced(sharedDirectory.resolve("defaults.json"), "shared/defaults.json")
        val publisherLayer =
            SourcedObject(publisher.document.fields - PUBLISHER_META, publisher.origin)
        val pipelineLayer = sourcedObject(
            JsonObject(
                pipeline.fields.filterKeys {
                    it !in PIPELINE_META
                }.mapValues { it.value.toJson() }
            ),
            pipelineOrigin
        )
        val languageLayer = SourcedObject(
            mapOf("words" to sourced(JsonPrimitive(language), LANGUAGE_ORIGIN)),
            LANGUAGE_ORIGIN
        )
        val layers = listOf(defaults, languageLayer) + templates +
            listOf(publisherLayer, pipelineLayer)

        val variables = linkedMapOf(
            "site" to publisher.homepage.trimEnd('/'),
            "id" to publisher.id,
            "language" to language
        )
        for (layer in listOf(defaults) + templates + listOf(publisherLayer)) {
            addVariables(layer, variables)
        }
        addVariables(pipeline, variables, pipelineOrigin)

        var merged: Sourced? = null
        for (layer in layers) {
            val withoutVariables = SourcedObject(layer.fields - "vars", layer.origin)
            merged = RecipeMerge.merge(merged, withoutVariables, "", layer.origin)
        }
        val mergedRecipe = merged as? SourcedObject
            ?: throw AuthoringException("$pipelineOrigin: merged recipe is not an object")

        val listNames = listVariableNames(mergedRecipe)
        val filled = fillVariables(mergedRecipe, variables - listNames) as SourcedObject
        checkVariables(filled, listNames, "")
        checkListIds(filled)
        val finished = RecipeFinish.finish(filled, pipelineOrigin)
        return FinishedRecipe(
            PipelineRef(publisher.id, language),
            finished.toJson(),
            originsOf(finished)
        )
    }

    fun buildAll(): List<FinishedRecipe> = pipelines().map { build(it.publisherId, it.language) }

    private data class Publisher(
        val id: String,
        val origin: String,
        val document: SourcedObject,
        val homepage: String
    )

    private fun readPublishers(): List<Publisher> {
        if (!publishersDirectory.isDirectory) {
            throw AuthoringException("publisher directory not found: $publishersDirectory")
        }
        val files = publishersDirectory.listFiles { file ->
            file.isFile && file.extension == "json"
        }
            ?.sortedBy(File::getName)
            .orEmpty()
        if (files.isEmpty()) {
            throw AuthoringException("no publisher files in $publishersDirectory")
        }
        val seen = linkedMapOf<String, String>()
        return files.map { file ->
            val origin = "publishers/${file.name}"
            val document = loadSourced(file, origin)
            val id = textOf(
                document.fields["id"]
                    ?: throw MergeException(origin, "id", "missing publisher id")
            )
                ?: throw MergeException(origin, "id", "publisher id must be text")
            seen[id]?.let { earlier ->
                throw MergeException(origin, "id", "duplicate publisher id $id, also in $earlier")
            }
            seen[id] = origin
            val homepage = textOf(
                document.fields["homepage"]
                    ?: throw MergeException(origin, "homepage", "missing homepage")
            )
                ?: throw MergeException(origin, "homepage", "homepage must be text")
            Publisher(id, origin, document, homepage)
        }
    }

    private fun templateLayers(
        publisher: Publisher,
        pipeline: SourcedObject,
        language: String
    ): List<SourcedObject> {
        val use = when (val value = pipeline.fields["use"]) {
            null -> return emptyList()

            is SourcedArray -> value.items

            else -> throw MergeException(
                publisher.origin,
                "pipelines.$language.use",
                "use needs a list of template names"
            )
        }
        return use.mapIndexed { index, value ->
            val name = textOf(value) ?: throw MergeException(
                publisher.origin,
                "pipelines.$language.use[$index]",
                "template name must be text"
            )
            val relative = "shared/templates/$name.json"
            val file = sharedDirectory.resolve("templates/$name.json")
            if (!file.isFile) {
                throw MergeException(
                    publisher.origin,
                    "pipelines.$language.use[$index]",
                    "template not found: $relative"
                )
            }
            loadSourced(file, relative)
        }
    }

    private fun addVariables(
        layer: SourcedObject,
        into: MutableMap<String, String>,
        origin: String = layer.origin
    ) {
        val vars = layer.fields["vars"] ?: return
        val values = vars as? SourcedObject
            ?: throw MergeException(origin, "vars", "vars must be an object")
        for ((name, value) in values.fields) {
            into[name] = textOf(value)
                ?: throw MergeException(origin, "vars.$name", "variable must be text")
        }
    }

    private fun loadSourced(file: File, origin: String): SourcedObject {
        if (!file.isFile) {
            throw AuthoringException("authoring file not found: $origin")
        }
        val text = file.readText(Charsets.UTF_8)
        val document = try {
            Json.parseToJsonElement(text)
        } catch (error: Exception) {
            throw AuthoringException("$origin: not valid JSON: ${error.message}")
        }
        return sourcedObject(withoutNotes(document), origin)
    }

    private fun withoutNotes(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.entries
                .filter { (name, _) -> name != "note" && name != "\$schema" }
                .associate { (name, value) -> name to withoutNotes(value) }
        )

        is JsonArray -> JsonArray(element.map(::withoutNotes))

        else -> element
    }

    private fun listVariableNames(recipe: SourcedObject): Set<String> {
        val names = mutableSetOf<String>()
        for (part in listOf("latest", "history")) {
            val lists = (
                (recipe.fields[part] as? SourcedObject)
                    ?.fields?.get("lists") as? SourcedArray
                ) ?: continue
            for (entry in lists.items) {
                val vars = (entry as? SourcedObject)?.fields?.get("vars") as? SourcedObject
                    ?: continue
                names += vars.fields.keys
            }
        }
        return names
    }

    private fun fillVariables(recipe: Sourced, variables: Map<String, String>): Sourced =
        when (recipe) {
            is SourcedObject -> recipe.copy(
                fields = recipe.fields.mapValues { (_, value) -> fillVariables(value, variables) }
            )

            is SourcedArray -> recipe.copy(
                items = recipe.items.map {
                    fillVariables(it, variables)
                }
            )

            is SourcedLiteral -> if (recipe.value.isString) {
                recipe.copy(value = JsonPrimitive(fillText(recipe.value.content, variables)))
            } else {
                recipe
            }
        }

    private fun fillText(text: String, variables: Map<String, String>): String {
        var current = text
        repeat(5) {
            val next = VARIABLE.replace(current) { match ->
                variables[match.groupValues[1]] ?: match.value
            }
            if (next == current) return current
            current = next
        }
        return current
    }

    private fun checkVariables(recipe: Sourced, listNames: Set<String>, path: String) {
        when (recipe) {
            is SourcedObject -> recipe.fields.forEach { (name, value) ->
                checkVariables(value, listNames, if (path.isEmpty()) name else "$path.$name")
            }

            is SourcedArray -> recipe.items.forEachIndexed { index, value ->
                checkVariables(value, listNames, "$path[$index]")
            }

            is SourcedLiteral -> if (recipe.value.isString) {
                for (match in VARIABLE.findAll(recipe.value.content)) {
                    val name = match.groupValues[1]
                    if (name !in listNames) {
                        throw MergeException(
                            recipe.origin,
                            path,
                            "unresolved variable ${match.value}"
                        )
                    }
                }
            }
        }
    }

    private fun checkListIds(recipe: SourcedObject) {
        for (part in listOf("latest", "history")) {
            val lists = (
                (recipe.fields[part] as? SourcedObject)
                    ?.fields?.get("lists") as? SourcedArray
                ) ?: continue
            val seen = mutableSetOf<String>()
            lists.items.forEachIndexed { index, entry ->
                val id =
                    textOf((entry as? SourcedObject)?.fields?.get("id") ?: return@forEachIndexed)
                        ?: return@forEachIndexed
                if (!seen.add(id)) {
                    throw MergeException(
                        entry.origin,
                        "$part.lists[$index].id",
                        "duplicate list id $id"
                    )
                }
            }
        }
    }

    private companion object {
        const val LANGUAGE_ORIGIN = "pipeline language"
        val VARIABLE = Regex("\\{\\{([\\w-]+)\\}\\}")
        val PUBLISHER_META = setOf("id", "name", "homepage", "pipelines")
        val PIPELINE_META = setOf("use", "vars", "state", "reason", "older")
    }
}
