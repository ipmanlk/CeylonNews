package xyz.navinda.ceylonnews.ingest.recipe

import com.google.re2j.Pattern
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Checks for the shared tables that are not language word tables. A bad table adds a
 * bundle problem naming the table, without refusing the pipelines in the bundle.
 */
object SharedTableRules {
    private val HOSTNAME =
        Regex("^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")
    private val LANGUAGE = Regex("^[a-z]{2}$")
    private val PUBLISHER = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
    private val BOT_FIELDS = setOf("title", "text", "script")

    /** Problems in one shared table. `name` is the bundle's table key. */
    fun problems(name: String, element: JsonElement): List<RecipeProblem> {
        val problems = mutableListOf<RecipeProblem>()
        fun bad(path: String, message: String) {
            val suffix = if (path.isEmpty()) "" else "/$path"
            problems += RecipeProblem(
                "bundle",
                "tables/$name$suffix",
                "the shared table $name is invalid: $message"
            )
        }
        when (name) {
            BundleTables.BOT_CHECKS -> botChecks(element, ::bad)
            BundleTables.AD_HOSTS -> adHosts(element, ::bad)
            BundleTables.RECOMMENDED -> recommended(element, ::bad)
            else -> bad("", "unknown shared table")
        }
        return problems
    }

    private fun botChecks(element: JsonElement, bad: (String, String) -> Unit) {
        val root = element as? JsonObject
        if (root == null) {
            bad("", "the table must be an object")
            return
        }
        for (key in root.keys) {
            if (key !in BOT_FIELDS) bad(key, "unknown key $key")
        }
        for (field in BOT_FIELDS) {
            val value = root[field]
            if (value == null) {
                bad(field, "$field must be a list of patterns")
                continue
            }
            checkPatterns(field, value, bad)
        }
    }

    private fun checkPatterns(
        field: String,
        element: JsonElement,
        bad: (String, String) -> Unit
    ) {
        val list = element as? JsonArray
        if (list == null) {
            bad(field, "$field must be a list of patterns")
            return
        }
        list.forEachIndexed { index, item ->
            val path = "$field[$index]"
            val text = (item as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
            when {
                text == null -> bad(path, "a pattern must be text")

                text.isBlank() -> bad(path, "a pattern cannot be empty")

                text.length > RecipeRules.MAX_PATTERN_CHARS -> bad(
                    path,
                    "a pattern is longer than ${RecipeRules.MAX_PATTERN_CHARS} characters"
                )

                runCatching { Pattern.compile(text) }.isFailure -> bad(
                    path,
                    "a pattern does not compile"
                )
            }
        }
    }

    private fun adHosts(element: JsonElement, bad: (String, String) -> Unit) {
        val root = element as? JsonObject
        if (root == null) {
            bad("", "the table must be an object")
            return
        }
        for (key in root.keys) {
            if (key != "hosts") bad(key, "unknown key $key")
        }
        val value = root["hosts"]
        if (value == null) {
            bad("hosts", "hosts must be a list of host names")
            return
        }
        val list = value as? JsonArray
        if (list == null) {
            bad("hosts", "hosts must be a list of host names")
            return
        }
        list.forEachIndexed { index, item ->
            val path = "hosts[$index]"
            val text = (item as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
            when {
                text == null -> bad(path, "a host must be text")
                !HOSTNAME.matches(text) -> bad(path, "$text is not a host name")
            }
        }
    }

    private fun recommended(element: JsonElement, bad: (String, String) -> Unit) {
        val root = element as? JsonObject
        if (root == null) {
            bad("", "the table must be an object")
            return
        }
        for ((language, value) in root) {
            if (!LANGUAGE.matches(language)) bad(language, "$language is not a language code")
            val ids = (value as? JsonArray)?.map { item ->
                (item as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
            }
            when {
                ids.isNullOrEmpty() -> bad(language, "$language must list publisher ids")

                ids.any { it == null || !PUBLISHER.matches(it) } ->
                    bad(language, "$language holds something that is not a publisher id")

                ids.toSet().size != ids.size -> bad(language, "$language repeats a publisher")
            }
        }
    }
}
