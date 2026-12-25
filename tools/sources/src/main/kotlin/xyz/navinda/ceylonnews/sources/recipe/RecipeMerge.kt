package xyz.navinda.ceylonnews.sources.recipe

import kotlinx.serialization.json.JsonPrimitive

/** A change the authoring files cannot apply, named by the file and the field it touches. */
internal class MergeException(val file: String, val field: String, detail: String) :
    IllegalArgumentException("$file: $field: $detail")

/** The merge rules of the recipe format, later layers winning over earlier ones. */
internal object RecipeMerge {
    private val LIST_OPERATIONS = setOf("\$first", "\$add", "\$remove")

    fun merge(base: Sourced?, layer: Sourced, field: String, file: String): Sourced {
        if (layer is SourcedObject && layer.fields.isNotEmpty() &&
            layer.fields.keys.all { it in LIST_OPERATIONS }
        ) {
            return mergeList(base, layer, field, file)
        }
        if (layer is SourcedObject) {
            return mergeObject(base, layer, field, file)
        }
        return layer
    }

    private fun mergeList(
        base: Sourced?,
        layer: SourcedObject,
        field: String,
        file: String
    ): SourcedArray {
        val inherited = when (base) {
            null -> emptyList()

            is SourcedArray -> base.items

            is SourcedObject -> listOf(base)

            is SourcedLiteral -> throw MergeException(
                file,
                field,
                "a list change cannot replace a value"
            )
        }
        var items = inherited
        val remove = arrayOperation(layer, "\$remove", field, file)
        for (entry in remove) {
            val element = entry.toJson()
            val index = items.indexOfFirst { it.toJson() == element }
            if (index < 0) {
                throw MergeException(file, field, "\$remove matches nothing: $element")
            }
            items = items.filterIndexed { position, _ -> position != index }
        }
        val first = arrayOperation(layer, "\$first", field, file)
        val add = arrayOperation(layer, "\$add", field, file)
        return SourcedArray(first + items + add, layer.origin)
    }

    private fun mergeObject(
        base: Sourced?,
        layer: SourcedObject,
        field: String,
        file: String
    ): SourcedObject {
        val reset = layer.fields["\$unset"]?.let(::isTrue) ?: false
        var fields = if (reset) emptyMap() else (base as? SourcedObject)?.fields.orEmpty()
        var changed = reset
        val written = if (reset) layer.fields - "\$unset" else layer.fields
        for ((name, value) in written) {
            val fieldName = if (field.isEmpty()) name else "$field.$name"
            if (isUnsetMarker(value)) {
                fields = fields - name
                changed = true
            } else {
                fields = fields + (name to merge(fields[name], value, fieldName, file))
                changed = true
            }
        }
        val origin = when {
            changed -> layer.origin
            base is SourcedObject -> base.origin
            else -> layer.origin
        }
        return SourcedObject(fields, origin)
    }

    private fun arrayOperation(
        layer: SourcedObject,
        name: String,
        field: String,
        file: String
    ): List<Sourced> {
        val operation = layer.fields[name] ?: return emptyList()
        return (operation as? SourcedArray)?.items
            ?: throw MergeException(file, field, "$name needs a list")
    }

    private fun isUnsetMarker(value: Sourced): Boolean =
        value is SourcedObject && value.fields.size == 1 &&
            value.fields["\$unset"]?.let(::isTrue) == true

    private fun isTrue(value: Sourced): Boolean =
        (value as? SourcedLiteral)?.value?.let { it.isString.not() && it.content == "true" }
            ?: false
}
