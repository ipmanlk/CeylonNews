package xyz.navinda.ceylonnews.ingest.recipe

import com.google.re2j.Pattern
import kotlinx.serialization.json.JsonElement
import xyz.navinda.ceylonnews.ingest.engine.time.RelativeUnit
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable

/**
 * The checks every word table must pass before the date readers and the cleaner
 * use it. One bad table refuses only the pipelines that name it, and the reason
 * names the table so the build can point at the file it came from.
 */
object WordTableRules {
    private val LANGUAGE = Regex("^[a-z]{2}$")

    /** Problems in one table. `name` is the bundle's table key or its authoring file. */
    fun problems(name: String, element: JsonElement): List<RecipeProblem> {
        val problems = mutableListOf<RecipeProblem>()
        fun bad(path: String, message: String) {
            val suffix = if (path.isEmpty()) "" else "/$path"
            problems += RecipeProblem(
                "bundle",
                "tables/$name$suffix",
                "the word table $name is invalid: $message"
            )
        }

        val table = try {
            WordTable.fromJson(element)
        } catch (error: Throwable) {
            bad("", reason(error))
            return problems
        }

        if (!LANGUAGE.matches(table.language)) {
            bad("language", "language must be two lowercase letters")
        }
        positionNames(table.months, "months", ::bad)
        positionNames(table.weekdays, "weekdays", ::bad)
        listNames(table.am, "am", ::bad)
        listNames(table.pm, "pm", ::bad)
        listNames(table.now, "now", ::bad)
        listNames(table.today, "today", ::bad)
        listNames(table.yesterday, "yesterday", ::bad)
        listNames(table.one, "one", ::bad)
        listNames(table.dateLabels, "date_labels", ::bad)
        listNames(table.sentenceEnds, "sentence_ends", ::bad)
        RelativeUnit.entries.forEach { unit ->
            val names = table.units[unit].orEmpty()
            if (names.isEmpty()) {
                bad("units/${unit.key}", "a unit needs at least one name")
            } else {
                listNames(names, "units/${unit.key}", ::bad)
            }
        }
        if (table.relative.isEmpty()) {
            bad("relative", "relative needs at least one phrase")
        }
        table.relative.forEachIndexed { index, template ->
            if ("{n}" !in template || "{unit}" !in template) {
                bad("relative[$index]", "a relative phrase needs {n} and {unit}")
            }
        }
        table.phrases.forEach { (phraseName, patterns) ->
            if (phraseName.isBlank()) {
                bad("phrases", "a phrase list needs a name")
            }
            if (patterns.isEmpty()) {
                bad("phrases/$phraseName", "a phrase list needs at least one pattern")
            }
            patterns.forEachIndexed { index, source ->
                val path = "phrases/$phraseName[$index]"
                if (source.isBlank()) {
                    bad(path, "a phrase pattern cannot be empty")
                } else if (source.length > RecipeRules.MAX_PATTERN_CHARS) {
                    bad(
                        path,
                        "a phrase is longer than ${RecipeRules.MAX_PATTERN_CHARS} characters"
                    )
                } else if (runCatching { Pattern.compile(source) }.isFailure) {
                    bad(path, "a phrase pattern does not compile")
                }
            }
        }
        return problems
    }

    private fun positionNames(
        positions: List<List<String>>,
        name: String,
        bad: (String, String) -> Unit
    ) {
        positions.forEachIndexed { index, names ->
            if (names.isEmpty() || names.all { it.isBlank() }) {
                bad("$name[$index]", "a name list needs at least one name")
            } else if (names.any { it.isBlank() }) {
                bad("$name[$index]", "a name cannot be empty")
            }
        }
    }

    private fun listNames(
        names: List<String>,
        path: String,
        bad: (String, String) -> Unit
    ) {
        if (names.any { it.isBlank() }) {
            bad(path, "a list cannot hold an empty value")
        }
    }

    private fun reason(error: Throwable): String =
        error.message?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: "the table could not be read"
}
