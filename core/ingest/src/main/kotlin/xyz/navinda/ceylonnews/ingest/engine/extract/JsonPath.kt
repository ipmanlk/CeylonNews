package xyz.navinda.ceylonnews.ingest.engine.extract

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * JSON paths written with dots and brackets: keys, `[0]` and `[*]`. Quoted brackets
 * read keys with special characters, such as `['wp:featuredmedia']`; a dotted key
 * may itself contain a colon. There are no filters or calculations.
 */
object JsonPath {
    /** The values the path selects, in document order. An empty path is the whole value. */
    fun read(root: JsonElement, path: String): List<JsonElement> {
        val steps = steps(path) ?: return emptyList()
        var values = listOf(root)
        for (step in steps) {
            values = values.flatMap { advance(it, step) }
        }
        return values
    }

    /** Whether this reader can walk the path. An empty path is the whole value. */
    fun isValid(path: String): Boolean = steps(path) != null

    /** Text form: strings and numbers; booleans and null are nothing. */
    fun text(value: JsonElement): String? = when (value) {
        is JsonObject, is JsonArray -> value.toString()

        is JsonNull -> null

        is JsonPrimitive -> when {
            value.isString -> value.content
            value.content == "true" || value.content == "false" -> null
            else -> value.content
        }
    }

    private sealed interface Step {
        data class Key(val name: String) : Step

        data class Index(val position: Int) : Step

        data object Every : Step
    }

    private fun steps(path: String): List<Step>? {
        val text = path.trim()
        val steps = mutableListOf<Step>()
        var index = 0
        while (index < text.length) {
            when (text[index]) {
                '.' -> index++

                '[' -> {
                    val bracket = bracket(text, index) ?: return null
                    steps += bracket.first
                    index = bracket.second
                }

                else -> {
                    val end = segmentEnd(text, index)
                    if (end == index) return null
                    steps += Step.Key(text.substring(index, end))
                    index = end
                }
            }
        }
        return steps
    }

    private fun segmentEnd(text: String, start: Int): Int {
        var index = start
        while (index < text.length && text[index] != '.' && text[index] != '[') index++
        return index
    }

    private fun bracket(text: String, start: Int): Pair<Step, Int>? {
        var index = start + 1
        while (index < text.length && text[index].isWhitespace()) index++
        if (index >= text.length) return null
        return when (val first = text[index]) {
            '*' -> afterClose(text, index + 1)?.let { Step.Every to it }

            '\'', '"' -> quoted(text, index, first)

            else -> {
                val end = text.indexOf(']', index)
                if (end < 0) return null
                val position = text.substring(index, end).trim().toIntOrNull() ?: return null
                Step.Index(position) to end + 1
            }
        }
    }

    private fun quoted(text: String, start: Int, quote: Char): Pair<Step, Int>? {
        val name = StringBuilder()
        var index = start + 1
        while (index < text.length) {
            val character = text[index]
            when {
                character == '\\' && index + 1 < text.length -> {
                    name.append(text[index + 1])
                    index += 2
                }

                character == quote -> {
                    val after = afterClose(text, index + 1) ?: return null
                    return Step.Key(name.toString()) to after
                }

                else -> {
                    name.append(character)
                    index++
                }
            }
        }
        return null
    }

    private fun afterClose(text: String, start: Int): Int? {
        var index = start
        while (index < text.length && text[index].isWhitespace()) index++
        if (index >= text.length || text[index] != ']') return null
        return index + 1
    }

    private fun advance(value: JsonElement, step: Step): List<JsonElement> = when (step) {
        is Step.Key -> {
            val parent = value as? JsonObject
            val child = parent?.get(step.name)
            if (child == null) emptyList() else listOf(child)
        }

        is Step.Index -> {
            val array = value as? JsonArray
            val child = array?.getOrNull(step.position)
            if (child == null) emptyList() else listOf(child)
        }

        Step.Every -> when (value) {
            is JsonArray -> value.toList()
            is JsonObject -> value.values.toList()
            else -> emptyList()
        }
    }
}
