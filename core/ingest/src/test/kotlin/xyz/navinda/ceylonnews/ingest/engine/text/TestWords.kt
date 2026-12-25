package xyz.navinda.ceylonnews.ingest.engine.text

import xyz.navinda.ceylonnews.ingest.engine.time.RelativeUnit
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.recipe.Clean
import xyz.navinda.ceylonnews.ingest.recipe.Tidy

/** Small invented word tables, so the rules read every phrase from a table. */
internal object TestWords {
    val ENGLISH: WordTable = WordTable(
        language = "en",
        months = listOf(
            listOf("january", "jan"), listOf("february", "feb"), listOf("march", "mar"),
            listOf("april", "apr"), listOf("may"), listOf("june", "jun"),
            listOf("july", "jul"), listOf("august", "aug"), listOf("september", "sep", "sept"),
            listOf("october", "oct"), listOf("november", "nov"), listOf("december", "dec")
        ),
        weekdays = weekdays(
            "monday",
            "tuesday",
            "wednesday",
            "thursday",
            "friday",
            "saturday",
            "sunday"
        ),
        am = listOf("am", "a.m."),
        pm = listOf("pm", "p.m."),
        now = listOf("now"),
        today = listOf("today"),
        yesterday = listOf("yesterday"),
        one = listOf("a", "an"),
        units = units(
            RelativeUnit.SECOND to listOf("second", "seconds"),
            RelativeUnit.MINUTE to listOf("minute", "minutes"),
            RelativeUnit.HOUR to listOf("hour", "hours"),
            RelativeUnit.DAY to listOf("day", "days"),
            RelativeUnit.WEEK to listOf("week", "weeks"),
            RelativeUnit.MONTH to listOf("month", "months"),
            RelativeUnit.YEAR to listOf("year", "years")
        ),
        relative = listOf("{n} {unit} ago", "a few seconds ago"),
        dateLabels = listOf("published", "posted", "updated", "last updated", "first published"),
        sentenceEnds = listOf(".", "!", "?", "\u2026"),
        phrases = mapOf(
            "promo" to listOf("^(?i)(?:subscribe|sign up|get our newsletter)"),
            "tags" to listOf("(?i)^tags?\\s*:"),
            "read_more" to listOf("(?i)^read more\\b"),
            "related" to listOf("(?i)related stories"),
            "legal" to listOf("(?i)(?:\u00a9|all rights reserved)")
        )
    )

    val SINHALA: WordTable = WordTable(
        language = "si",
        months = monthsAt(4 to "මැයි", 11 to "දෙසැම්බර්"),
        weekdays = weekdays(),
        am = listOf("පෙ.ව."),
        pm = listOf("ප.ව."),
        now = listOf("දැන්"),
        today = listOf("අද"),
        yesterday = listOf("ඊයේ"),
        one = listOf("එක"),
        units = units(
            RelativeUnit.MINUTE to listOf("මිනිත්තු"),
            RelativeUnit.HOUR to listOf("පැය"),
            RelativeUnit.DAY to listOf("දින")
        ),
        relative = listOf("{n} {unit} පෙර", "{unit} {n} කට පෙර"),
        dateLabels = listOf("පළ කළේ"),
        sentenceEnds = listOf(".", "!", "?", "\u2026"),
        phrases = mapOf("promo" to listOf("දායක වන්න"))
    )

    val TAMIL: WordTable = WordTable(
        language = "ta",
        months = monthsAt(4 to "மே", 11 to "டிசம்பர்"),
        weekdays = weekdays(),
        am = listOf("மு.ப."),
        pm = listOf("பி.ப."),
        now = listOf("இப்போது"),
        today = listOf("இன்று"),
        yesterday = listOf("நேற்று"),
        one = listOf("ஒரு"),
        units = units(
            RelativeUnit.MINUTE to listOf("நிமிடங்கள்"),
            RelativeUnit.HOUR to listOf("மணி"),
            RelativeUnit.DAY to listOf("நாட்கள்")
        ),
        relative = listOf("{n} {unit} முன்"),
        dateLabels = listOf("வெளியிடப்பட்டது"),
        sentenceEnds = listOf(".", "!", "?", "\u2026"),
        phrases = mapOf("promo" to listOf("சந்தா"))
    )

    fun combined(language: WordTable): WordTable = WordTable.combine(ENGLISH, language)

    fun noTidy(): Tidy = Tidy(
        repeatedTitle = false,
        sectionLabel = false,
        trailingLinks = false,
        dateLines = false,
        legalFooter = false
    )

    fun plain(remove: List<String> = emptyList(), removeWords: List<String> = emptyList()): Clean =
        Clean(remove = remove, removeWords = removeWords, tidy = noTidy())

    private fun monthsAt(vararg entries: Pair<Int, String>): List<List<String>> {
        val list = MutableList(12) { emptyList<String>() }
        entries.forEach { (index, name) -> list[index] = listOf(name) }
        return list
    }

    private fun months(vararg names: String): List<List<String>> =
        List(12) { index -> listOfNotNull(names.getOrNull(index)) }

    private fun weekdays(vararg names: String): List<List<String>> =
        List(7) { index -> listOfNotNull(names.getOrNull(index)) }

    private fun weekdays(): List<List<String>> = List(7) { emptyList() }

    private fun units(
        vararg groups: Pair<RelativeUnit, List<String>>
    ): Map<RelativeUnit, List<String>> =
        RelativeUnit.entries.associateWith { unit ->
            groups.firstOrNull { it.first == unit }?.second.orEmpty()
        }
}
