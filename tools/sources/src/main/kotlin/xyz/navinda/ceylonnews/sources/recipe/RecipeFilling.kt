package xyz.navinda.ceylonnews.sources.recipe

import kotlinx.serialization.json.JsonPrimitive

/** Collects the variables a layer defines, later layers winning. */
internal fun addVariables(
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

/** The variable names the list entries use, which stay as placeholders for the app. */
internal fun listVariableNames(recipe: SourcedObject): Set<String> {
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

/** Replaces every variable outside the list vars with its value. */
internal fun fillVariables(recipe: Sourced, variables: Map<String, String>): Sourced =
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

/** Fails on a variable that is neither a list var nor defined by a layer. */
internal fun checkVariables(recipe: Sourced, listNames: Set<String>, path: String) {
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

/** Fails on a duplicate list id inside one part. */
internal fun checkListIds(recipe: SourcedObject) {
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

private val VARIABLE = Regex("\\{\\{([\\w-]+)\\}\\}")
