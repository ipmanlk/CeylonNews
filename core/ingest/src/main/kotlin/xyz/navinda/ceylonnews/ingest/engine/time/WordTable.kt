package xyz.navinda.ceylonnews.ingest.engine.time

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The unit names a relative date can use. */
enum class RelativeUnit(val key: String, val seconds: Long) {
    SECOND("second", 1L),
    MINUTE("minute", 60L),
    HOUR("hour", 3_600L),
    DAY("day", 86_400L),
    WEEK("week", 604_800L),
    MONTH("month", 2_592_000L),
    YEAR("year", 31_536_000L)
}

/**
 * One language file. Every language-specific date word is read from here rather than
 * from the phone's locale data.
 */
data class WordTable(
    val language: String,
    val months: List<List<String>>,
    val weekdays: List<List<String>>,
    val am: List<String>,
    val pm: List<String>,
    val now: List<String>,
    val today: List<String>,
    val yesterday: List<String>,
    val one: List<String>,
    val units: Map<RelativeUnit, List<String>>,
    val relative: List<String>,
    val dateLabels: List<String>,
    val sentenceEnds: List<String>,
    val phrases: Map<String, List<String>>
) {
    companion object {
        /** Reads a word table from an already parsed JSON value. */
        fun fromJson(element: JsonElement): WordTable {
            val root = element as? JsonObject
                ?: throw IllegalArgumentException("A word table must be a JSON object")
            fun required(name: String): JsonElement = root[name]
                ?: throw IllegalArgumentException("A word table needs $name")

            val months = nestedStrings(required("months"), "months")
            val weekdays = nestedStrings(required("weekdays"), "weekdays")
            require(months.size == 12) { "months must have 12 entries" }
            require(weekdays.size == 7) { "weekdays must have 7 entries" }

            val unitsObject = required("units") as? JsonObject
                ?: throw IllegalArgumentException("units must be a JSON object")
            val units = RelativeUnit.entries.associateWith { unit ->
                val value = unitsObject[unit.key]
                    ?: throw IllegalArgumentException("units needs ${unit.key}")
                strings(value, "units.${unit.key}")
            }

            val phrasesObject = required("phrases") as? JsonObject
                ?: throw IllegalArgumentException("phrases must be a JSON object")
            val phrases = phrasesObject.mapValues { (name, value) ->
                strings(value, "phrases.$name")
            }

            return WordTable(
                language = text(required("language"), "language"),
                months = months,
                weekdays = weekdays,
                am = strings(required("am"), "am"),
                pm = strings(required("pm"), "pm"),
                now = strings(required("now"), "now"),
                today = strings(required("today"), "today"),
                yesterday = strings(required("yesterday"), "yesterday"),
                one = strings(required("one"), "one"),
                units = units,
                relative = strings(required("relative"), "relative"),
                dateLabels = strings(required("date_labels"), "date_labels"),
                sentenceEnds = strings(required("sentence_ends"), "sentence_ends"),
                phrases = phrases
            )
        }

        fun fromJson(text: String): WordTable = fromJson(Json.Default.parseToJsonElement(text))

        /**
         * The English table is always used together with the pipeline's own table, so
         * English words still work on Sinhala and Tamil pages.
         */
        fun combine(english: WordTable, language: WordTable): WordTable {
            if (english === language) return language
            return WordTable(
                language = language.language,
                months = joinLists(english.months, language.months),
                weekdays = joinLists(english.weekdays, language.weekdays),
                am = (english.am + language.am).distinct(),
                pm = (english.pm + language.pm).distinct(),
                now = (english.now + language.now).distinct(),
                today = (english.today + language.today).distinct(),
                yesterday = (english.yesterday + language.yesterday).distinct(),
                one = (english.one + language.one).distinct(),
                units = RelativeUnit.entries.associateWith { unit ->
                    ((english.units[unit].orEmpty() + language.units[unit].orEmpty())).distinct()
                },
                relative = (english.relative + language.relative).distinct(),
                dateLabels = (english.dateLabels + language.dateLabels).distinct(),
                sentenceEnds = (english.sentenceEnds + language.sentenceEnds).distinct(),
                phrases = mergePhrases(english.phrases, language.phrases)
            )
        }

        private fun joinLists(
            first: List<List<String>>,
            second: List<List<String>>
        ): List<List<String>> = first.indices.map { index ->
            (first[index] + second[index]).distinct()
        }

        private fun mergePhrases(
            first: Map<String, List<String>>,
            second: Map<String, List<String>>
        ): Map<String, List<String>> {
            val names = (first.keys + second.keys).toSet()
            return names.associateWith { name ->
                (first[name].orEmpty() + second[name].orEmpty()).distinct()
            }
        }

        private fun nestedStrings(element: JsonElement, name: String): List<List<String>> {
            val list = element as? JsonArray
                ?: throw IllegalArgumentException("$name must be a list")
            return list.mapIndexed { index, entry ->
                strings(entry, "$name[$index]")
            }
        }

        private fun strings(element: JsonElement, name: String): List<String> {
            val list = element as? JsonArray
                ?: throw IllegalArgumentException("$name must be a list")
            return list.mapIndexed { index, entry ->
                text(entry, "$name[$index]")
            }
        }

        private fun text(element: JsonElement, name: String): String {
            val value = element as? JsonPrimitive
                ?: throw IllegalArgumentException("$name must be text")
            if (!value.isString) {
                throw IllegalArgumentException("$name must be text")
            }
            return value.content
        }
    }
}
