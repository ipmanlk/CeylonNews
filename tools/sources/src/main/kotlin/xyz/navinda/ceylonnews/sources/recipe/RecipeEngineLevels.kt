package xyz.navinda.ceylonnews.sources.recipe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import xyz.navinda.ceylonnews.ingest.recipe.EngineLevel

/** Works out the lowest engine level a finished recipe needs from the shared registry. */
internal object RecipeEngineLevels {
    private val registry = EngineLevel.fields()
    private val VALUE_FIELDS =
        setOf("ref", "url", "title", "time", "excerpt", "image", "body", "published", "updated")

    private enum class Kind { GENERIC, EXTRACTOR, TEXT_OP, BLOCK_OP, IMAGE_SOURCE, FETCH_BODY }

    fun minimum(recipe: JsonObject): Int {
        val used = linkedSetOf<String>()
        walk(recipe, "", Kind.GENERIC, used)
        return used.maxOfOrNull(EngineLevel::since) ?: EngineLevel.CURRENT
    }

    private fun walk(
        element: JsonElement,
        path: String,
        kind: Kind,
        used: MutableSet<String>
    ) {
        when (kind) {
            Kind.EXTRACTOR -> walkExtractor(element, used)
            Kind.TEXT_OP -> walkOperation(element, "text_op", used)
            Kind.BLOCK_OP -> walkOperation(element, "block_op", used)
            Kind.IMAGE_SOURCE -> walkImageSource(element, path, used)
            Kind.FETCH_BODY -> walkFetchBody(element, used)
            Kind.GENERIC -> walkGeneric(element, path, used)
        }
    }

    private fun walkGeneric(element: JsonElement, path: String, used: MutableSet<String>) {
        when (element) {
            is JsonArray -> element.forEach { walkGeneric(it, path, used) }

            is JsonObject -> element.forEach { (name, value) ->
                val child = childPath(path, name)
                register(child, used)
                when (val kind = childKind(path, name, value, used)) {
                    null -> when (value) {
                        is JsonObject -> walkGeneric(value, child, used)
                        is JsonArray -> walkGeneric(value, child, used)
                        else -> Unit
                    }

                    else -> walk(value, child, kind, used)
                }
            }

            else -> Unit
        }
    }

    private fun childKind(
        parent: String,
        name: String,
        value: JsonElement,
        used: MutableSet<String>
    ): Kind? {
        if (parent == "card" && name in setOf("title", "excerpt")) return Kind.TEXT_OP
        if (parent.endsWith(".clean") && name in setOf("leading", "trailing", "anywhere")) {
            return Kind.BLOCK_OP
        }
        if (parent == "article.image" && name == "from") return Kind.IMAGE_SOURCE
        if (parent.endsWith("fetch") && name == "body") return Kind.FETCH_BODY
        if (parent.endsWith(".embedded")) {
            if (name == "find") return Kind.EXTRACTOR
            if (name in setOf("join", "decode", "match")) {
                used += "parse.embedded.$name"
                return null
            }
        }
        if (parent.endsWith(".prepare") && name == "take") {
            (value as? JsonObject)?.forEach { (_, entry) ->
                walk(entry, "", Kind.EXTRACTOR, used)
            }
            return null
        }
        if (parent.endsWith(".pager") && name == "take") return Kind.EXTRACTOR
        if (parent.endsWith(".checks") && name == "value") return Kind.EXTRACTOR
        return if (isValueField(parent, name)) Kind.EXTRACTOR else null
    }

    private fun isValueField(parent: String, name: String): Boolean = when {
        name !in VALUE_FIELDS -> false
        parent.endsWith(".parse") -> true
        parent == "article" -> name != "image"
        parent.endsWith("article.from") -> true
        else -> false
    }

    private fun walkExtractor(element: JsonElement, used: MutableSet<String>) {
        when (element) {
            is JsonArray -> element.forEach { walkExtractor(it, used) }

            is JsonObject -> element.forEach { (name, value) ->
                used += "extractor.$name"
                if (name == "then") walk(value, "", Kind.EXTRACTOR, used)
            }

            else -> Unit
        }
    }

    private fun walkOperation(element: JsonElement, part: String, used: MutableSet<String>) {
        when (element) {
            is JsonArray -> element.forEach { walkOperation(it, part, used) }
            is JsonObject -> element.forEach { (name, _) -> used += "$part.$name" }
            else -> Unit
        }
    }

    private fun walkImageSource(element: JsonElement, path: String, used: MutableSet<String>) {
        when (element) {
            is JsonArray -> element.forEach { walkImageSource(it, path, used) }

            is JsonObject -> {
                used += "image_source.extractor"
                walkExtractor(element, used)
            }

            is JsonPrimitive -> {
                if (element.contentOrNull in setOf("card", "body")) {
                    used += "image_source.${element.contentOrNull}"
                }
            }
        }
    }

    private fun walkFetchBody(element: JsonElement, used: MutableSet<String>) {
        if (element !is JsonObject) return
        used += "fetch.body"
        element.forEach { (name, _) -> used += "fetch.body.$name" }
    }

    private fun register(path: String, used: MutableSet<String>) {
        val key = when {
            path in registry -> path
            else -> registry.filter { path.endsWith(".$it") }.maxByOrNull(String::length)
        }
        if (key != null) used += key
    }

    private fun childPath(path: String, name: String): String =
        if (path.isEmpty()) name else "$path.$name"
}
