package xyz.navinda.ceylonnews.sources.recipe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * An authoring JSON value with the file it came from. Objects and arrays keep one origin
 * per leaf, so a merged recipe can show where each final value was written.
 */
internal sealed interface Sourced {
    val origin: String

    fun toJson(): JsonElement
}

internal data class SourcedObject(val fields: Map<String, Sourced>, override val origin: String) :
    Sourced {
    override fun toJson(): JsonObject = JsonObject(
        fields.mapValues { (_, value) ->
            value.toJson()
        }
    )
}

internal data class SourcedArray(val items: List<Sourced>, override val origin: String) : Sourced {
    override fun toJson(): JsonArray = JsonArray(items.map { it.toJson() })
}

internal data class SourcedLiteral(val value: JsonPrimitive, override val origin: String) :
    Sourced {
    override fun toJson(): JsonElement = value
}

internal fun sourced(element: JsonElement, origin: String): Sourced = when (element) {
    is JsonObject -> SourcedObject(
        element.mapValues { (_, value) ->
            sourced(value, origin)
        },
        origin
    )

    is JsonArray -> SourcedArray(element.map { sourced(it, origin) }, origin)

    is JsonPrimitive -> SourcedLiteral(element, origin)
}

internal fun sourcedObject(element: JsonElement, origin: String): SourcedObject =
    sourced(element, origin) as? SourcedObject
        ?: throw IllegalArgumentException("$origin: expected a JSON object")

internal fun textOf(value: Sourced): String? =
    (value as? SourcedLiteral)?.value?.takeIf(JsonPrimitive::isString)?.content

internal fun originsOf(recipe: Sourced): Map<String, String> {
    val origins = linkedMapOf<String, String>()
    collectOrigins(recipe, "", origins)
    return origins
}

private fun collectOrigins(recipe: Sourced, path: String, into: MutableMap<String, String>) {
    when (recipe) {
        is SourcedObject -> if (recipe.fields.isEmpty()) {
            into[path.ifEmpty { "recipe" }] = recipe.origin
        } else {
            recipe.fields.forEach { (name, value) ->
                collectOrigins(value, if (path.isEmpty()) name else "$path.$name", into)
            }
        }

        is SourcedArray -> if (recipe.items.isEmpty()) {
            into[path.ifEmpty { "recipe" }] = recipe.origin
        } else {
            recipe.items.forEachIndexed { index, value ->
                collectOrigins(value, "$path[$index]", into)
            }
        }

        is SourcedLiteral -> into[path.ifEmpty { "recipe" }] = recipe.origin
    }
}
